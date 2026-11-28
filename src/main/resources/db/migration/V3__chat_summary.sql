-- One running summary per conversation of the messages that have left the 20-message chat window.
-- Amounts and rates are removed before it is stored (ConversationSummarizer), so it is never a source of
-- financial figures. Deleted with its conversation (DELETE /api/chat/{id}) and by ChatRetention.

CREATE TABLE chat_summary (
    conversation_id VARCHAR(64) PRIMARY KEY,
    summary         TEXT        NOT NULL,
    updated_at      TIMESTAMP   NOT NULL
);
