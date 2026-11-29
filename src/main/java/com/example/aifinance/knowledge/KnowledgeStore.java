package com.example.aifinance.knowledge;

import java.util.List;
import java.util.Map;

/** Storage for indexed passages. */
public interface KnowledgeStore {

    /** One passage ready to be stored. page is null for plain-text files. */
    record NewChunk(Integer page, String content, float[] embedding) {
    }

    /** A passage found by a search; score is cosine similarity (1 = same meaning). */
    record Match(SourceMetadata metadata, Integer page, String content, double score) {
    }

    /** File name to content hash, for everything currently indexed. */
    Map<String, String> indexedFiles();

    /** Replaces all passages of a file in one transaction. */
    void replace(String fileName, String contentHash, SourceMetadata metadata, List<NewChunk> chunks);

    void delete(String fileName);

    /** The most similar passages, best first. */
    List<Match> nearest(float[] query, int limit);
}
