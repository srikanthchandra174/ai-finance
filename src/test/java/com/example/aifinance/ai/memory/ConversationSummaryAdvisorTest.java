package com.example.aifinance.ai.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

class ConversationSummaryAdvisorTest {

    private final InMemorySummaryStore store = new InMemorySummaryStore();
    private final ConversationSummaryAdvisor advisor = new ConversationSummaryAdvisor(
            new ConversationSummarizer(in -> in, store, new InMemoryChatMemoryRepository(), Runnable::run));

    private static ChatClientRequest request(String conversationId) {
        return ChatClientRequest.builder()
                .prompt(new Prompt(List.of(new SystemMessage("SYSTEM PROMPT"), new UserMessage("what if 55?"))))
                .context(Map.of(ChatMemory.CONVERSATION_ID, conversationId))
                .build();
    }

    @Test
    void theSummaryIsAppendedToTheSystemPromptAsBackground() {
        store.save("c1", "- Compared retiring at 50 with 55.");
        var out = advisor.before(request("c1"), null);
        var messages = out.prompt().getInstructions();
        assertEquals(2, messages.size()); // no extra message: the system prompt stays first and single
        String system = assertInstanceOf(SystemMessage.class, messages.getFirst()).getText();
        assertTrue(system.startsWith("SYSTEM PROMPT"));
        assertTrue(system.contains("## Earlier in this conversation"));
        assertTrue(system.contains("background only"));
        assertTrue(system.endsWith("- Compared retiring at 50 with 55."));
        assertEquals("what if 55?", messages.get(1).getText());
    }

    @Test
    void noSummaryLeavesTheRequestAlone() {
        var in = request("c2");
        assertSame(in, advisor.before(in, null));
    }

    @Test
    void runsBeforeChatMemoryAndOutsideTheToolLoop() {
        assertTrue(advisor.getOrder() < Advisor.DEFAULT_CHAT_MEMORY_PRECEDENCE_ORDER);
    }
}
