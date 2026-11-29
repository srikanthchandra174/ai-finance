package com.example.aifinance.knowledge;

import java.sql.Date;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** pgvector storage. Vectors are passed as text ("[0.1,0.2]") and cast, so no extra JDBC type is needed. */
class JdbcKnowledgeStore implements KnowledgeStore {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    JdbcKnowledgeStore(JdbcTemplate jdbc, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    @Override
    public Map<String, String> indexedFiles() {
        Map<String, String> files = new HashMap<>();
        jdbc.query("SELECT DISTINCT file_name, content_hash FROM knowledge_chunk",
                rs -> {
                    files.put(rs.getString(1), rs.getString(2));
                });
        return files;
    }

    @Override
    public void replace(String fileName, String contentHash, SourceMetadata m, List<NewChunk> chunks) {
        transaction.executeWithoutResult(status -> {
            delete(fileName);
            for (int i = 0; i < chunks.size(); i++) {
                NewChunk c = chunks.get(i);
                jdbc.update("""
                        INSERT INTO knowledge_chunk (file_name, chunk_index, content_hash, source, title, source_url,
                            source_date, effective_date, page, content, embedding)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS vector))""",
                        fileName, i, contentHash, m.source().name(), m.title(), m.url(), Date.valueOf(m.sourceDate()),
                        Date.valueOf(m.effectiveDate()), c.page(), c.content(), Arrays.toString(c.embedding()));
            }
        });
    }

    @Override
    public void delete(String fileName) {
        jdbc.update("DELETE FROM knowledge_chunk WHERE file_name = ?", fileName);
    }

    @Override
    public List<Match> nearest(float[] query, int limit) {
        String vector = Arrays.toString(query);
        return jdbc.query("""
                SELECT source, title, source_url, source_date, effective_date, page, content,
                       1 - (embedding <=> CAST(? AS vector)) AS score
                FROM knowledge_chunk ORDER BY embedding <=> CAST(? AS vector) LIMIT ?""",
                (rs, row) -> new Match(
                        new SourceMetadata(SourceIssuer.valueOf(rs.getString("source")), rs.getString("title"),
                                rs.getString("source_url"), rs.getDate("source_date").toLocalDate(),
                                rs.getDate("effective_date").toLocalDate()),
                        rs.getObject("page", Integer.class), rs.getString("content"), rs.getDouble("score")),
                vector, vector, limit);
    }
}
