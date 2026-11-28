package com.example.aifinance.ai.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;

class ConversationSummarizerTest {

    private final InMemorySummaryStore store = new InMemorySummaryStore();
    private final InMemoryChatMemoryRepository messages = new InMemoryChatMemoryRepository();
    private final List<String> modelInputs = new ArrayList<>();

    private ConversationSummarizer summarizer(UnaryOperator<String> reply, Executor executor) {
        return new ConversationSummarizer(in -> {
            modelInputs.add(in);
            return reply.apply(in);
        }, store, messages, executor);
    }

    private void conversationExists(String id) {
        messages.saveAll(id, List.of(new UserMessage("still here")));
    }

    @Test
    void theModelNeverSeesAmountsAndTheEarlierSummaryIsMerged() {
        conversationExists("c1");
        store.save("c1", "- Asked about retiring at 50.");
        var s = summarizer(in -> "- Asked about retiring at 50.\n- Saved the HDFC savings account.", Runnable::run);
        s.evicted("c1", List.of(new UserMessage("I have 10 lakh in HDFC savings, save it"),
                new AssistantMessage("Preview: HDFC savings ₹10,00,000 (10 lakh). Shall I save it?")));

        String input = modelInputs.getFirst();
        assertTrue(input.contains("Earlier summary:\n- Asked about retiring at 50."));
        assertTrue(input.contains("User: I have [amount] in HDFC savings, save it"));
        assertTrue(input.contains("Assistant: Preview: HDFC savings [amount] ([amount]). Shall I save it?"));
        assertFalse(input.contains("10,00,000") || input.contains("10 lakh"));
        assertEquals("- Asked about retiring at 50.\n- Saved the HDFC savings account.", store.find("c1").orElseThrow());
    }

    @Test
    void anAmountTheModelWritesAnywayIsRemovedBeforeSaving() {
        conversationExists("c1");
        summarizer(in -> "- Has ₹12 lakh in an FD at 7.1%.", Runnable::run)
                .evicted("c1", List.of(new UserMessage("my FD"), new AssistantMessage("noted")));
        assertEquals("- Has [amount] in an FD at [rate].", store.find("c1").orElseThrow());
    }

    @Test
    void aFailedCallKeepsThePreviousSummary() {
        conversationExists("c1");
        store.save("c1", "- earlier");
        summarizer(in -> {
            throw new IllegalStateException("provider down");
        }, Runnable::run).evicted("c1", List.of(new UserMessage("hi"), new AssistantMessage("hello")));
        assertEquals("- earlier", store.find("c1").orElseThrow());
    }

    @Test
    void nothingToSummariseMeansNoModelCall() {
        conversationExists("c1");
        summarizer(in -> "x", Runnable::run).evicted("c1",
                List.of(new SystemMessage("system"), new AssistantMessage("")));
        assertTrue(modelInputs.isEmpty());
        assertNull(ConversationSummarizer.input(null, List.of(new UserMessage(" "))));
    }

    @Test
    void aConversationDeletedWhileTheUpdateWasQueuedGetsNoSummary() {
        List<Runnable> queued = new ArrayList<>();
        conversationExists("c1");
        var s = summarizer(in -> "- summary", queued::add);
        s.evicted("c1", List.of(new UserMessage("hi"), new AssistantMessage("hello")));

        messages.deleteByConversationId("c1"); // what SummarizingChatMemory.clear does first
        s.forget("c1");
        queued.forEach(Runnable::run); // the queued update runs after the delete
        assertTrue(store.find("c1").isEmpty());
    }

    @Test
    void longSummariesAreCutAtALineBreak() {
        String line = "- " + "a".repeat(97) + "\n"; // 100 characters
        String cleaned = ConversationSummarizer.clean(line.repeat(30));
        assertTrue(cleaned.length() <= ConversationSummarizer.MAX_SUMMARY_CHARS);
        assertTrue(cleaned.endsWith("a"));
        assertEquals(20, cleaned.lines().count());
    }
}
