package com.example.aifinance.chatbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ConversationEvidenceTest {

    @Test
    void keepsTheLastTenTurnsPerConversation() {
        ConversationEvidence e = new ConversationEvidence();
        for (int i = 1; i <= 12; i++) {
            e.add("c1", new ConversationEvidence.Turn("turn " + i, List.of(i)));
        }
        List<ConversationEvidence.Turn> turns = e.earlier("c1");
        assertEquals(10, turns.size());
        assertEquals("turn 3", turns.getFirst().userMessage()); // turns 1 and 2 fell out of the window
        assertTrue(e.earlier("other").isEmpty());
    }

    @Test
    void conversationsDoNotShareEvidence() {
        ConversationEvidence e = new ConversationEvidence();
        e.add("a", new ConversationEvidence.Turn("I have 12 lakh", List.of()));
        assertTrue(e.earlier("b").isEmpty());
    }
}
