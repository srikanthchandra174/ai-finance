package com.example.aifinance.controller;

import com.example.aifinance.ai.guard.NumberConsistencyChecker;
import com.example.aifinance.ai.tools.PendingChanges;
import com.example.aifinance.ai.tools.ToolCallRecorder;
import com.example.aifinance.ai.tools.ToolCallRecorder.ToolCall;
import com.example.aifinance.chatbot.ConversationEvidence;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ChatController {

    public record ChatRequest(
            @NotBlank @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9-]+") String conversationId,
            @NotBlank @Size(max = 4000) String message) {
    }

    /**
     * reply: the model's explanation.
     * calculations: the raw Java results the reply is based on; the UI shows them so you can check.
     * warnings: rupee amounts in the reply that do not match any calculation or your own message
     *           in this or the recent turns of the conversation.
     */
    public record ChatResponse(String reply, List<ToolCall> calculations, List<String> warnings) {
    }

    /** One earlier message, for redrawing a conversation after a reload or restart. role is "user" or "assistant". */
    public record HistoryMessage(String role, String text) {
    }

    private final ChatClient chatClient;
    private final NumberConsistencyChecker checker;
    private final ConversationEvidence evidence = new ConversationEvidence();

    private final PendingChanges pendingChanges;
    private final ChatMemory chatMemory;

    public ChatController(ChatClient chatClient, NumberConsistencyChecker checker, PendingChanges pendingChanges,
                          ChatMemory chatMemory) {
        this.chatClient = chatClient;
        this.checker = checker;
        this.pendingChanges = pendingChanges;
        this.chatMemory = chatMemory;
    }

    /**
     * The stored messages of a conversation (the last 20), so the chat page can show them again. Only the user's
     * messages and the replies: tool calls and their results are not part of chat memory. Old replies are shown
     * as history; calculation cards and warnings are not re-checked for them.
     */
    @GetMapping("/api/chat/{conversationId}/history")
    public List<HistoryMessage> history(
            @PathVariable @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9-]+") String conversationId) {
        return chatMemory.get(conversationId).stream()
                .filter(m -> m.getMessageType() == MessageType.USER || m.getMessageType() == MessageType.ASSISTANT)
                .filter(m -> m.getText() != null && !m.getText().isBlank())
                .map(m -> new HistoryMessage(m.getMessageType() == MessageType.USER ? "user" : "assistant", m.getText()))
                .toList();
    }

    /**
     * Deletes a conversation for good: its stored messages, any change still waiting for a yes, and the number
     * checker's record of it. Financial data in the profile is not touched.
     */
    @DeleteMapping("/api/chat/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9-]+") String conversationId) {
        chatMemory.clear(conversationId);
        pendingChanges.forget(conversationId);
        evidence.forget(conversationId);
    }

    @PostMapping("/api/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        // Lets a change proposed in the previous turn be confirmed only if this message is a clear yes.
        pendingChanges.beginTurn(request.conversationId(), request.message());
        ToolCallRecorder.start();
        String reply;
        List<ToolCall> calls;
        try {
            reply = chatClient.prompt()
                    .user(request.message())
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, request.conversationId()))
                    .toolContext(Map.of(PendingChanges.CONVERSATION_ID, request.conversationId()))
                    .call()
                    .content();
        } finally {
            calls = ToolCallRecorder.finish();
        }
        List<Object> results = calls.stream().map(ToolCall::result).map(Object.class::cast).toList();

        // Check against this turn plus the recent turns the model can still see in its chat memory.
        List<ConversationEvidence.Turn> earlier = evidence.earlier(request.conversationId());
        List<Object> knownResults = new ArrayList<>();
        StringBuilder knownUserText = new StringBuilder();
        for (ConversationEvidence.Turn t : earlier) {
            knownResults.addAll(t.toolResults());
            knownUserText.append(t.userMessage()).append('\n');
        }
        knownResults.addAll(results);
        knownUserText.append(request.message());
        evidence.add(request.conversationId(), new ConversationEvidence.Turn(request.message(), results));

        List<String> warnings = new ArrayList<>(checker.check(reply, knownUserText.toString(), knownResults));
        if (pendingChanges.endTurn(request.conversationId(), reply)) {
            warnings.addFirst(PendingChanges.NOT_CONFIRMED_WARNING);
        }
        return new ChatResponse(reply, calls, List.copyOf(warnings));
    }
}
