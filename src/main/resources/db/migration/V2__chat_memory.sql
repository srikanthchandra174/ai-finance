-- Chat history for Spring AI's JdbcChatMemoryRepository, so conversations survive an app restart.
-- Same layout as Spring AI 2.0's schema-postgresql.sql, created here because Flyway owns the schema.
-- conversation_id is 64 wide (not 36) to match the ids ChatController accepts.
--
-- This is conversation text only. Financial state stays in the profile tables and is always read
-- through tools; the model must never treat an amount from this history as the current value.

CREATE TABLE spring_ai_chat_memory (
    conversation_id VARCHAR(64) NOT NULL,
    content         TEXT        NOT NULL,
    type            VARCHAR(10) NOT NULL CHECK (type IN ('USER', 'ASSISTANT', 'SYSTEM', 'TOOL')),
    "timestamp"     TIMESTAMP   NOT NULL,
    sequence_id     BIGINT      NOT NULL
);

CREATE INDEX spring_ai_chat_memory_conversation_id_timestamp_idx
    ON spring_ai_chat_memory (conversation_id, "timestamp");

CREATE INDEX spring_ai_chat_memory_conversation_id_sequence_id_idx
    ON spring_ai_chat_memory (conversation_id, sequence_id);
