package com.example.aifinance.knowledge;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits text into overlapping passages. A passage ends at a paragraph, line or sentence break where one is
 * available, so a rule and its limit tend to stay together; the overlap covers the cases where they do not.
 */
final class Chunker {

    static final int MAX_CHARS = 1500;
    static final int OVERLAP_CHARS = 200;

    private static final String[] BREAKS = {"\n\n", "\n", ". ", " "};

    private Chunker() {
    }

    static List<String> split(String text) {
        String t = text.replace("\r\n", "\n").strip();
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < t.length()) {
            int end = Math.min(start + MAX_CHARS, t.length());
            if (end < t.length()) {
                end = breakBefore(t, start, end);
            }
            String chunk = t.substring(start, end).strip();
            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }
            if (end >= t.length()) {
                break;
            }
            // Start the next passage a little earlier, on a word boundary.
            int next = t.indexOf(' ', end - OVERLAP_CHARS);
            start = next >= 0 && next < end ? next + 1 : end;
        }
        return chunks;
    }

    /** The best break in the second half of the window, so passages never become tiny. */
    private static int breakBefore(String t, int start, int end) {
        for (String separator : BREAKS) {
            int at = t.lastIndexOf(separator, end - separator.length());
            if (at > start + MAX_CHARS / 2) {
                return at + separator.length();
            }
        }
        return end;
    }
}
