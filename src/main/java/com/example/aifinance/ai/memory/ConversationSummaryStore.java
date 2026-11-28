package com.example.aifinance.ai.memory;

import java.util.Optional;

/** Where the running summary of each conversation is kept. */
public interface ConversationSummaryStore {

    Optional<String> find(String conversationId);

    void save(String conversationId, String summary);

    void delete(String conversationId);
}
