package com.example.aifinance.ai.memory;

import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.Message;

/**
 * The same window as Spring AI's MessageWindowChatMemory (the last {@code maxMessages} messages are kept and
 * sent to the model), except that messages leaving the window are handed to the {@link ConversationSummarizer}
 * instead of disappearing. The window size must stay in step with ConversationEvidence (10 turns = 20 messages),
 * which is unaffected: the summary contains no amounts.
 *
 * <p>Only user messages and replies are stored here (MessageChatMemoryAdvisor never stores the system prompt),
 * so unlike MessageWindowChatMemory there is no special handling of system messages.
 */
public class SummarizingChatMemory implements ChatMemory {

    private final ChatMemoryRepository repository;
    private final int maxMessages;
    private final ConversationSummarizer summarizer;

    public SummarizingChatMemory(ChatMemoryRepository repository, int maxMessages, ConversationSummarizer summarizer) {
        if (maxMessages < 2) {
            throw new IllegalArgumentException("maxMessages must be at least 2.");
        }
        this.repository = repository;
        this.maxMessages = maxMessages;
        this.summarizer = summarizer;
    }

    @Override
    public void add(String conversationId, List<Message> messages) {
        List<Message> all = new ArrayList<>(repository.findByConversationId(conversationId));
        all.addAll(messages);
        int overflow = all.size() - maxMessages;
        if (overflow <= 0) {
            repository.saveAll(conversationId, all);
            return;
        }
        List<Message> evicted = List.copyOf(all.subList(0, overflow));
        repository.saveAll(conversationId, List.copyOf(all.subList(overflow, all.size())));
        summarizer.evicted(conversationId, evicted);
    }

    @Override
    public List<Message> get(String conversationId) {
        return repository.findByConversationId(conversationId);
    }

    @Override
    public void clear(String conversationId) {
        repository.deleteByConversationId(conversationId);
        summarizer.forget(conversationId);
    }
}
