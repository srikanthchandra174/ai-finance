package com.example.aifinance.chatbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class ChatRetentionTest {

    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    void deletesConversationsWhoseNewestMessageIsOlderThanTheCutoff() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(4);
        var retention = new ChatRetention(jdbc, 90, Clock.fixed(NOW, ZoneOffset.UTC));
        assertEquals(4, retention.deleteInactive());
        verify(jdbc).update(eq(ChatRetention.DELETE_INACTIVE),
                eq(Timestamp.from(Instant.parse("2026-08-29T10:00:00Z")))); // 90 days earlier
        verify(jdbc).update(ChatRetention.DELETE_ORPHAN_SUMMARIES); // their summaries go too
    }

    @Test
    void zeroDaysKeepsEverything() {
        new ChatRetention(jdbc, 0, Clock.fixed(NOW, ZoneOffset.UTC)).deleteInactive();
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void negativeDaysAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new ChatRetention(jdbc, -1, Clock.systemUTC()));
    }
}
