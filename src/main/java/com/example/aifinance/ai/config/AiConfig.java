package com.example.aifinance.ai.config;

import com.example.aifinance.ai.guard.NumberConsistencyChecker;
import com.example.aifinance.ai.memory.ConversationSummarizer;
import com.example.aifinance.ai.memory.ConversationSummaryAdvisor;
import com.example.aifinance.ai.memory.JdbcConversationSummaryStore;
import com.example.aifinance.ai.memory.SummarizingChatMemory;
import com.example.aifinance.ai.tools.FinanceTools;
import com.example.aifinance.ai.tools.KnowledgeTools;
import com.example.aifinance.ai.tools.ToolCallRecorder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepository;
import org.springframework.ai.chat.memory.repository.jdbc.PostgresChatMemoryRepositoryDialect;
import org.springframework.beans.factory.ObjectProvider;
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
 *       ({@code spring_ai_chat_memory}) so a conversation survives a restart. Older messages are folded into a
 *       running summary with no amounts in it ({@code chat_summary}; {@code finai.chat.summary.enabled}).</li>
 *   <li>Financial memory: the PostgreSQL profile, reached only through tools. The model never
 *       "remembers" a balance from chat history; it reads the current value.</li>
 *   <li>Knowledge memory: dated passages from official sources in pgvector ({@code knowledge_chunk}), reached
 *       only through the searchOfficialRules tool; off unless {@code finai.knowledge.enabled}.</li>
 * </ol>
 */
@Configuration
public class AiConfig {

    /** Must match the window ConversationEvidence uses for the number checker (10 turns = 20 messages). */
    public static final int CHAT_MEMORY_MESSAGES = 20;

    @Bean
    ChatMemoryRepository chatMemoryRepository(JdbcTemplate jdbcTemplate) {
        return JdbcChatMemoryRepository.builder()
                .jdbcTemplate(jdbcTemplate)
                .dialect(new PostgresChatMemoryRepositoryDialect())
                .build();
    }

    /** One background thread: summaries are updated in order and never delay a reply. */
    @Bean(destroyMethod = "shutdown")
    ExecutorService summaryExecutor() {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "chat-summary");
            t.setDaemon(true);
            return t;
        });
    }

    /** Its own ChatClient (the builder is prototype-scoped): no tools, no memory, only the summary prompt. */
    @Bean
    ConversationSummarizer conversationSummarizer(ChatClient.Builder builder, JdbcTemplate jdbcTemplate,
                                                  ChatMemoryRepository repository, ExecutorService summaryExecutor,
                                                  @Value("classpath:prompts/summary-prompt.md") Resource prompt)
            throws IOException {
        ChatClient client = builder.defaultSystem(prompt.getContentAsString(StandardCharsets.UTF_8)).build();
        return new ConversationSummarizer(text -> client.prompt().user(text).call().content(),
                new JdbcConversationSummaryStore(jdbcTemplate, Clock.systemDefaultZone()), repository,
                summaryExecutor);
    }

    @Bean
    ChatMemory chatMemory(ChatMemoryRepository repository, ConversationSummarizer summarizer,
                          @Value("${finai.chat.summary.enabled:true}") boolean summaries) {
        // Kept in PostgreSQL so a conversation survives a restart. The window still applies: only the last
        // 20 messages are kept per conversation and sent to the model. Pending saves are NOT kept (PendingChanges
        // is in memory), so a "yes" after a restart can never apply a change proposed before it.
        if (summaries) {
            return new SummarizingChatMemory(repository, CHAT_MEMORY_MESSAGES, summarizer);
        }
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(repository)
                .maxMessages(CHAT_MEMORY_MESSAGES)
                .build();
    }

    @Bean
    ChatClient chatClient(ChatClient.Builder builder, ChatMemory chatMemory, FinanceTools tools,
                          ObjectProvider<KnowledgeTools> knowledgeTools,
                          ConversationSummarizer summarizer,
                          @Value("${finai.chat.summary.enabled:true}") boolean summaries,
                          @Value("classpath:prompts/system-prompt.md") Resource systemPrompt) throws IOException {
        List<Advisor> advisors = new ArrayList<>();
        if (summaries) {
            advisors.add(new ConversationSummaryAdvisor(summarizer));
        }
        advisors.add(MessageChatMemoryAdvisor.builder(chatMemory).build());
        List<Object> toolObjects = new ArrayList<>(List.of(tools));
        knowledgeTools.ifAvailable(toolObjects::add);
        return builder
                .defaultSystem(systemPrompt.getContentAsString(StandardCharsets.UTF_8))
                .defaultAdvisors(advisors)
                .defaultTools((Object[]) ToolCallRecorder.recordingCallbacks(toolObjects.toArray()))
                .build();
    }

    @Bean
    NumberConsistencyChecker numberConsistencyChecker() {
        return new NumberConsistencyChecker();
    }
}
