package com.example.aifinance.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.aifinance.ai.tools.PendingChanges;
import com.example.aifinance.controller.ChatController.HistoryMessage;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;

/** The history endpoint redraws only what the user typed and the replies, never system text or empty turns. */
class ChatHistoryTest {

    private final ChatMemory memory = MessageWindowChatMemory.builder().maxMessages(20).build();
    private final PendingChanges pending = new PendingChanges();
    private final ChatController controller = new ChatController(null, null, pending, memory);

    @Test
    void returnsUserMessagesAndRepliesInOrder() {
        memory.add("c1", List.of(new UserMessage("I have 10 lakh in my HDFC savings account"),
                new AssistantMessage("Here's the preview. Shall I save it?"),
                new UserMessage("yes"),
                new AssistantMessage("Saved.")));
        assertEquals(List.of(
                new HistoryMessage("user", "I have 10 lakh in my HDFC savings account"),
                new HistoryMessage("assistant", "Here's the preview. Shall I save it?"),
                new HistoryMessage("user", "yes"),
                new HistoryMessage("assistant", "Saved.")), controller.history("c1"));
    }

    @Test
    void leavesOutSystemTextAndEmptyReplies() {
        memory.add("c2", List.of(new SystemMessage("system prompt"), new UserMessage("hi"),
                new AssistantMessage("")));
        assertEquals(List.of(new HistoryMessage("user", "hi")), controller.history("c2"));
    }

    @Test
    void conversationsAreSeparateAndUnknownOnesAreEmpty() {
        memory.add("c3", List.of(new UserMessage("only in c3")));
        assertTrue(controller.history("someone-else").isEmpty());
        assertEquals(1, controller.history("c3").size());
    }

    @Test
    void deleteRemovesOnlyThatConversation() {
        memory.add("keep", List.of(new UserMessage("keep me")));
        memory.add("gone", List.of(new UserMessage("I have 10 lakh in HDFC"), new AssistantMessage("Saved.")));
        pending.beginTurn("gone", "I have 10 lakh in HDFC");

        controller.delete("gone");

        assertTrue(controller.history("gone").isEmpty());
        assertEquals(1, controller.history("keep").size());
        // Nothing is held for it any more: the next turn starts a fresh conversation without error.
        pending.beginTurn("gone", "yes");
    }
}
