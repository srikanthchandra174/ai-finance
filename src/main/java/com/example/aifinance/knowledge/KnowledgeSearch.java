package com.example.aifinance.knowledge;

import com.example.aifinance.ai.memory.AmountRedactor;
import java.util.List;

/**
 * Finds official passages for a question. Amounts and rates are removed from the query first: it is sent to the
 * embedding provider, and the user's figures are not needed to find a rule.
 */
public class KnowledgeSearch {

    private final KnowledgeStore store;
    private final Embedder embedder;
    private final int maxResults;
    private final double minScore;

    public KnowledgeSearch(KnowledgeStore store, Embedder embedder, int maxResults, double minScore) {
        this.store = store;
        this.embedder = embedder;
        this.maxResults = maxResults;
        this.minScore = minScore;
    }

    public List<KnowledgeStore.Match> search(String query) {
        float[] vector = embedder.embed(List.of(AmountRedactor.redact(query))).getFirst();
        return store.nearest(vector, maxResults).stream().filter(m -> m.score() >= minScore).toList();
    }
}
