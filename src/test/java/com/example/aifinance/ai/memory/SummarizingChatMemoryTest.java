package com.example.aifinance.ai.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

/** Same window as MessageWindowChatMemory, but what leaves it goes to the summary. */
class SummarizingChatMemoryTest {

    private final InMemoryChatMemoryRepository repository = new InMemoryChatMemoryRepository();
    private final InMemorySummaryStore store = new InMemorySummaryStore();
    private final List<String> modelInputs = new ArrayList<>();
    private final ConversationSummarizer summarizer = new ConversationSummarizer(in -> {
        modelInputs.add(in);
        return "- summary " + modelInputs.size();
    }, store, repository, Runnable::run);
    private final ChatMemory memory = new SummarizingChatMemory(repository, 20, summarizer);

    private static void turn(ChatMemory m, int n) {
        m.add("c1", new UserMessage("question " + n));
        m.add("c1", new AssistantMessage("answer " + n));
    }

    @Test
    void keepsTheSameWindowAsMessageWindowChatMemory() {
        ChatMemory plain = MessageWindowChatMemory.builder().maxMessages(20).build();
        for (int n = 1; n <= 13; n++) {
            turn(memory, n);
            turn(plain, n);
        }
        List<Message> kept = memory.get("c1");
        assertEquals(20, kept.size());
        assertEquals(plain.get("c1").stream().map(Message::getText).toList(), kept.stream().map(Message::getText).toList());
        assertEquals("question 4", kept.getFirst().getText());
    }

    @Test
    void messagesLeavingTheWindowAreSummarisedOldestFirst() {
        for (int n = 1; n <= 10; n++) {
            turn(memory, n);
        }
        assertTrue(modelInputs.isEmpty()); // 20 messages: nothing has left the window yet
        turn(memory, 11);
        // The question of turn 11 pushes out "question 1"; its answer pushes out "answer 1".
        assertEquals(2, modelInputs.size());
        assertTrue(modelInputs.get(0).contains("User: question 1\n"));
        assertTrue(modelInputs.get(1).contains("Earlier summary:\n- summary 1"));
        assertTrue(modelInputs.get(1).contains("Assistant: answer 1\n"));
        assertEquals("- summary 2", store.find("c1").orElseThrow());
    }

    @Test
    void clearDeletesMessagesAndSummary() {
        for (int n = 1; n <= 11; n++) {
            turn(memory, n);
        }
        memory.clear("c1");
        assertTrue(memory.get("c1").isEmpty());
        assertTrue(store.find("c1").isEmpty());
    }
}
