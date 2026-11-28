package com.example.aifinance.ai.memory;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Test stand-in for the chat_summary table. */
class InMemorySummaryStore implements ConversationSummaryStore {

    final Map<String, String> rows = new ConcurrentHashMap<>();

    @Override
    public Optional<String> find(String conversationId) {
        return Optional.ofNullable(rows.get(conversationId));
    }

    @Override
    public void save(String conversationId, String summary) {
        rows.put(conversationId, summary);
    }

    @Override
    public void delete(String conversationId) {
        rows.remove(conversationId);
    }
}
