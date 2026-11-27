package com.example.aifinance.chatbot;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes stored conversations with no activity for {@code finai.chat.retention-days} (default 90; 0 keeps them
 * forever). Chat text can contain amounts the user typed, so it should not pile up. Runs at startup and daily.
 * Only chat history is deleted; the financial profile is never touched. Logs counts only, never content.
 */
@Component
public class ChatRetention {

    private static final Logger log = LoggerFactory.getLogger(ChatRetention.class);

    // A conversation's last activity is the time of its newest stored message.
    static final String DELETE_INACTIVE = """
            DELETE FROM spring_ai_chat_memory WHERE conversation_id IN (
                SELECT conversation_id FROM spring_ai_chat_memory
                GROUP BY conversation_id HAVING max("timestamp") < ?)""";

    private final JdbcTemplate jdbc;
    private final int retentionDays;
    private final Clock clock;

    @Autowired
    public ChatRetention(JdbcTemplate jdbc, @Value("${finai.chat.retention-days:90}") int retentionDays) {
        this(jdbc, retentionDays, Clock.systemDefaultZone());
    }

    ChatRetention(JdbcTemplate jdbc, int retentionDays, Clock clock) {
        if (retentionDays < 0) {
            throw new IllegalArgumentException("finai.chat.retention-days cannot be negative.");
        }
        this.jdbc = jdbc;
        this.retentionDays = retentionDays;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        deleteInactive();
    }

    @Scheduled(cron = "0 30 3 * * *")
    public void daily() {
        deleteInactive();
    }

    /** Returns the number of message rows deleted. */
    int deleteInactive() {
        if (retentionDays == 0) {
            return 0;
        }
        // Spring AI stores the timestamp as local time without a zone, so compare in the JVM's local time too.
        Instant cutoff = clock.instant().minus(Duration.ofDays(retentionDays));
        int rows = jdbc.update(DELETE_INACTIVE, Timestamp.from(cutoff));
        if (rows > 0) {
            log.info("Deleted {} chat messages from conversations inactive for more than {} days", rows, retentionDays);
        }
        return rows;
    }
}
