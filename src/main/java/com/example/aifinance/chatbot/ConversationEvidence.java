package com.example.aifinance.chatbot;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the user said and what Java calculated in the recent turns of each conversation, so the number
 * checker accepts a figure quoted from an earlier turn ("at 50 you needed ₹34,662 extra") but still flags
 * anything new. The window matches the chat memory (20 messages = 10 turns): the model cannot quote what
 * it no longer sees, so neither may the checker accept it.
 *
 * <p>In memory only, like the chat memory, and never logged. Bounded per conversation and in total.
 */
public class ConversationEvidence {

    public record Turn(String userMessage, List<Object> toolResults) {
    }

    private static final int MAX_TURNS = 10;
    private static final int MAX_CONVERSATIONS = 50;

    private final Map<String, Deque<Turn>> turns = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Deque<Turn>> eldest) {
            return size() > MAX_CONVERSATIONS;
        }
    };

    public synchronized List<Turn> earlier(String conversationId) {
        Deque<Turn> d = turns.get(conversationId);
        return d == null ? List.of() : List.copyOf(d);
    }

    public synchronized void forget(String conversationId) {
        turns.remove(conversationId);
    }

    public synchronized void add(String conversationId, Turn turn) {
        Deque<Turn> d = turns.computeIfAbsent(conversationId, k -> new ArrayDeque<>());
        d.addLast(turn);
        while (d.size() > MAX_TURNS) {
            d.removeFirst();
        }
    }
}
