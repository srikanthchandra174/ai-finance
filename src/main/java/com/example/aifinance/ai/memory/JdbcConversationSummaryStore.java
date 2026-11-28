package com.example.aifinance.ai.memory;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/** The {@code chat_summary} table (Flyway V3). */
public class JdbcConversationSummaryStore implements ConversationSummaryStore {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public JdbcConversationSummaryStore(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public Optional<String> find(String conversationId) {
        return jdbc.queryForList("SELECT summary FROM chat_summary WHERE conversation_id = ?", String.class,
                conversationId).stream().findFirst();
    }

    @Override
    public void save(String conversationId, String summary) {
        // Local time without a zone, like spring_ai_chat_memory's timestamp.
        jdbc.update("""
                INSERT INTO chat_summary (conversation_id, summary, updated_at) VALUES (?, ?, ?)
                ON CONFLICT (conversation_id) DO UPDATE SET summary = EXCLUDED.summary,
                    updated_at = EXCLUDED.updated_at""",
                conversationId, summary, Timestamp.from(clock.instant()));
    }

    @Override
    public void delete(String conversationId) {
        jdbc.update("DELETE FROM chat_summary WHERE conversation_id = ?", conversationId);
    }
}
