package com.example.aifinance.ai.config;

import com.example.aifinance.ai.guard.NumberConsistencyChecker;
import com.example.aifinance.ai.tools.FinanceTools;
import com.example.aifinance.ai.tools.ToolCallRecorder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

/**
 * Provider-agnostic AI wiring. The code depends only on ChatClient; which model sits behind it
 * is decided by the starter on the classpath and application.yml.
 *
 * <p>Three kinds of memory, kept separate on purpose:
 * <ol>
 *   <li>Conversation memory: the last few messages (this class, in-memory window).</li>
 *   <li>Financial memory: the PostgreSQL profile, reached only through tools. The model never
 *       "remembers" a balance from chat history; it reads the current value.</li>
 *   <li>Knowledge memory (RAG over pgvector): Phase 3. Not built yet.</li>
 * </ol>
 */
@Configuration
public class AiConfig {

    @Bean
    ChatMemory chatMemory() {
        // In-memory: history is lost on restart. Acceptable for Phase 1 because the important state
        // (your finances) lives in PostgreSQL, not in the chat history.
        return MessageWindowChatMemory.builder().maxMessages(20).build();
    }

    @Bean
    ChatClient chatClient(ChatClient.Builder builder, ChatMemory chatMemory, FinanceTools tools,
                          @Value("classpath:prompts/system-prompt.md") Resource systemPrompt) throws IOException {
        return builder
                .defaultSystem(systemPrompt.getContentAsString(StandardCharsets.UTF_8))
                .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
                .defaultTools((Object[]) ToolCallRecorder.recordingCallbacks(tools))
                .build();
    }

    @Bean
    NumberConsistencyChecker numberConsistencyChecker() {
        return new NumberConsistencyChecker();
    }
}
