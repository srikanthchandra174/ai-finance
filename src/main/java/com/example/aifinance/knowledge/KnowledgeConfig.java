package com.example.aifinance.knowledge;

import com.example.aifinance.ai.tools.KnowledgeTools;
import java.nio.file.Path;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Wired only when finai.knowledge.enabled=true; otherwise the model has no search tool at all. */
@Configuration
@ConditionalOnProperty(name = "finai.knowledge.enabled", havingValue = "true")
public class KnowledgeConfig {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeConfig.class);

    @Bean
    KnowledgeStore knowledgeStore(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        return new JdbcKnowledgeStore(jdbc, new TransactionTemplate(transactions));
    }

    @Bean
    Embedder embedder(EmbeddingModel model, @Value("${spring.ai.openai.embedding.api-key:}") String apiKey) {
        // Without its own key Spring AI would fall back to the chat key and send it to the embedding provider.
        if (apiKey.isBlank()) {
            throw new IllegalStateException("The knowledge base is enabled but FINAI_EMBEDDING_API_KEY is not set.");
        }
        return model::embed;
    }

    @Bean
    KnowledgeTools knowledgeTools(KnowledgeStore store, Embedder embedder,
                                  @Value("${finai.knowledge.max-results:5}") int maxResults,
                                  @Value("${finai.knowledge.min-score:0.35}") double minScore) {
        return new KnowledgeTools(new KnowledgeSearch(store, embedder, maxResults, minScore),
                Clock.systemDefaultZone());
    }

    @Bean
    ApplicationRunner knowledgeIndexing(KnowledgeStore store, Embedder embedder,
                                        @Value("${finai.knowledge.dir:knowledge}") String folder,
                                        @Value("${spring.ai.openai.embedding.model}") String model) {
        KnowledgeIndexer indexer = new KnowledgeIndexer(Path.of(folder), store, embedder, model);
        return args -> {
            try {
                KnowledgeIndexer.Report r = indexer.sync();
                log.info("Knowledge base: {} indexed, {} unchanged, {} removed, {} rejected.", r.indexed().size(),
                        r.unchanged().size(), r.removed().size(), r.rejected().size());
                r.rejected().forEach(line -> log.warn("Knowledge file not indexed - {}", line));
            } catch (Exception e) {
                // The rest of the app does not depend on the knowledge base.
                log.warn("Knowledge indexing failed: {}", e.getMessage());
            }
        };
    }
}
