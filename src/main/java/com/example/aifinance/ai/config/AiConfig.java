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
import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepository;
import org.springframework.ai.chat.memory.repository.jdbc.PostgresChatMemoryRepositoryDialect;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Provider-agnostic AI wiring. The code depends only on ChatClient; which model sits behind it
 * is decided by the starter on the classpath and application.yml.
 *
 * <p>Three kinds of memory, kept separate on purpose:
 * <ol>
 *   <li>Conversation memory: the last 20 messages per conversation, stored in PostgreSQL
 *       ({@code spring_ai_chat_memory}) so a conversation survives a restart.</li>
 *   <li>Financial memory: the PostgreSQL profile, reached only through tools. The model never
 *       "remembers" a balance from chat history; it reads the current value.</li>
 *   <li>Knowledge memory (RAG over pgvector): Phase 3. Not built yet.</li>
 * </ol>
 */
@Configuration
public class AiConfig {

    /** Must match the window ConversationEvidence uses for the number checker (10 turns = 20 messages). */
    public static final int CHAT_MEMORY_MESSAGES = 20;

    @Bean
    ChatMemory chatMemory(JdbcTemplate jdbcTemplate) {
        // Kept in PostgreSQL so a conversation survives a restart. The window still applies: only the last
        // 20 messages are kept per conversation. Pending saves are NOT kept (PendingChanges is in memory),
        // so a "yes" after a restart can never apply a change proposed before it.
        var repository = JdbcChatMemoryRepository.builder()
                .jdbcTemplate(jdbcTemplate)
                .dialect(new PostgresChatMemoryRepositoryDialect())
                .build();
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(repository)
                .maxMessages(CHAT_MEMORY_MESSAGES)
                .build();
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
