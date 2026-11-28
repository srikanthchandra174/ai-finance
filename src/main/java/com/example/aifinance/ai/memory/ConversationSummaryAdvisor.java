package com.example.aifinance.ai.memory;

import java.util.Optional;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;

/**
 * Appends the conversation's summary to the system prompt, marked as background only.
 *
 * <p>Not returned from ChatMemory as its own message: MessageChatMemoryAdvisor moves only the first system
 * message to the front, so a summary system message would push the real system prompt into the middle, and a
 * summary sent as a user message could be taken as the user's own words. Runs before the memory advisor and
 * outside the tool loop, so it is applied once per request.
 */
public class ConversationSummaryAdvisor implements BaseAdvisor {

    static final String HEADING = """


            ## Earlier in this conversation
            Summary of the part of this conversation that is older than the messages you can see. Amounts and \
            rates were removed from it on purpose ([amount], [rate]). It is background only: never quote it as the \
            user's words or as a current figure. For any amount, read the profile with tools or ask the user again.

            """;

    private final ConversationSummarizer summaries;

    public ConversationSummaryAdvisor(ConversationSummarizer summaries) {
        this.summaries = summaries;
    }

    @Override
    public ChatClientRequest before(ChatClientRequest request, AdvisorChain chain) {
        Object id = request.context().get(ChatMemory.CONVERSATION_ID);
        Optional<String> summary = id == null ? Optional.empty() : summaries.summary(id.toString());
        if (summary.isEmpty() || summary.get().isBlank()) {
            return request;
        }
        return request.mutate()
                .prompt(request.prompt().augmentSystemMessage(system -> system.mutate()
                        .text(system.getText() + HEADING + summary.get()).build()))
                .build();
    }

    @Override
    public ChatClientResponse after(ChatClientResponse response, AdvisorChain chain) {
        return response;
    }

    @Override
    public int getOrder() {
        return Advisor.DEFAULT_CHAT_MEMORY_PRECEDENCE_ORDER - 100;
    }
}
