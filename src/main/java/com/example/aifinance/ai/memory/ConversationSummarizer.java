package com.example.aifinance.ai.memory;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;

/**
 * Keeps one running summary per conversation of the messages that have left the chat window.
 *
 * <ul>
 *   <li>Runs on {@code executor} (a single background thread in the app), so the reply is never delayed. The
 *       next turn uses whatever summary is stored by then.</li>
 *   <li>Amounts and rates are removed by {@link AmountRedactor} from what the model is given AND from what it
 *       returns, so a summary can never carry a figure forward.</li>
 *   <li>If the model call fails, the previous summary stays and those messages are left out of it. Logs never
 *       contain conversation text.</li>
 * </ul>
 */
public class ConversationSummarizer {

    public static final int MAX_SUMMARY_CHARS = 2000;

    private static final Logger log = LoggerFactory.getLogger(ConversationSummarizer.class);

    private final UnaryOperator<String> model;
    private final ConversationSummaryStore store;
    private final ChatMemoryRepository messages;
    private final Executor executor;

    /**
     * @param model    takes the summarisation input (earlier summary + messages leaving the window) and returns
     *                 the new summary; in the app a plain ChatClient call with prompts/summary-prompt.md
     * @param messages the chat memory repository, used to skip a conversation deleted in the meantime
     */
    public ConversationSummarizer(UnaryOperator<String> model, ConversationSummaryStore store,
                                  ChatMemoryRepository messages, Executor executor) {
        this.model = model;
        this.store = store;
        this.messages = messages;
        this.executor = executor;
    }

    /** Messages that just left the window, oldest first. */
    public void evicted(String conversationId, List<Message> evicted) {
        List<Message> copy = List.copyOf(evicted);
        executor.execute(() -> update(conversationId, copy));
    }

    public Optional<String> summary(String conversationId) {
        return store.find(conversationId);
    }

    /**
     * Deletes the summary now, and again after any update already queued for this conversation, so a summary
     * being written while the conversation is deleted cannot survive it.
     */
    public void forget(String conversationId) {
        store.delete(conversationId);
        executor.execute(() -> store.delete(conversationId));
    }

    void update(String conversationId, List<Message> evicted) {
        String input = input(store.find(conversationId).orElse(null), evicted);
        if (input == null) {
            return;
        }
        try {
            String summary = clean(model.apply(input));
            if (summary.isBlank() || messages.findByConversationId(conversationId).isEmpty()) {
                return; // nothing usable, or the conversation was deleted meanwhile
            }
            store.save(conversationId, summary);
        } catch (RuntimeException e) {
            log.warn("Could not update a conversation summary ({}); the oldest messages are left out of it.",
                    e.getClass().getSimpleName());
        }
    }

    /** Null when there is nothing to add (no user or assistant text among the evicted messages). */
    static String input(String previousSummary, List<Message> evicted) {
        StringBuilder lines = new StringBuilder();
        for (Message m : evicted) {
            String text = m.getText();
            if (text == null || text.isBlank()) {
                continue;
            }
            if (m.getMessageType() == MessageType.USER) {
                lines.append("User: ");
            } else if (m.getMessageType() == MessageType.ASSISTANT) {
                lines.append("Assistant: ");
            } else {
                continue;
            }
            lines.append(AmountRedactor.redact(text.strip())).append('\n');
        }
        if (lines.isEmpty()) {
            return null;
        }
        return "Earlier summary:\n"
                + (previousSummary == null || previousSummary.isBlank() ? "(none)" : previousSummary)
                + "\n\nMessages to add to it, oldest first:\n" + lines;
    }

    /** Redacts again (the model may restore a figure) and caps the length at a line break. */
    static String clean(String summary) {
        String s = AmountRedactor.redact(summary == null ? "" : summary).strip();
        if (s.length() <= MAX_SUMMARY_CHARS) {
            return s;
        }
        int cut = s.lastIndexOf('\n', MAX_SUMMARY_CHARS);
        return s.substring(0, cut > 0 ? cut : MAX_SUMMARY_CHARS).strip();
    }
}
