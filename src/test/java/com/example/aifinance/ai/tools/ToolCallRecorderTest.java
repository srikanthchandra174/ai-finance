package com.example.aifinance.ai.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.example.aifinance.calculation.EmergencyFundCalculator;
import com.example.aifinance.calculation.GoalCalculator;
import com.example.aifinance.calculation.LoanCalculator;
import com.example.aifinance.calculation.LumpsumCalculator;
import com.example.aifinance.calculation.PrepayVsInvestCalculator;
import com.example.aifinance.calculation.RetirementCalculator;
import com.example.aifinance.calculation.SipCalculator;
import com.example.aifinance.profile.ProfileService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

/**
 * Runs the real ChatClient tool loop (ToolCallingAdvisor + DefaultToolCallingManager) against a stub
 * model, so it fails if a Spring AI upgrade moves blocking tool execution off the calling thread.
 */
class ToolCallRecorderTest {

    /** Turn 1: asks for two tools at once. Turn 2: asks for one more. Turn 3: plain text answer. */
    static final class ScriptedModel implements ChatModel {
        final AtomicInteger round = new AtomicInteger();
        final List<List<Message>> prompts = new ArrayList<>();

        @Override
        public ChatOptions getOptions() {
            return ToolCallingChatOptions.builder().build();
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt.getInstructions());
            AssistantMessage out = switch (round.getAndIncrement()) {
                case 0 -> AssistantMessage.builder().content("").toolCalls(List.of(
                        new AssistantMessage.ToolCall("c1", "function", "calculateEmi",
                                "{\"principal\":1000000,\"annualInterestPercent\":8.5,\"tenureMonths\":240}"),
                        new AssistantMessage.ToolCall("c2", "function", "calculateLumpsum",
                                "{\"amount\":100000,\"years\":10}"))).build();
                case 1 -> AssistantMessage.builder().content("").toolCalls(List.of(
                        new AssistantMessage.ToolCall("c3", "function", "calculateSip",
                                "{\"monthlyAmount\":10000,\"years\":10}"))).build();
                default -> AssistantMessage.builder().content("done").build();
            };
            return new ChatResponse(List.of(new Generation(out)));
        }
    }

    private static FinanceTools tools() {
        return new FinanceTools(mock(ProfileService.class), new SipCalculator(), new LumpsumCalculator(),
                new LoanCalculator(), new RetirementCalculator(), new GoalCalculator(), new PrepayVsInvestCalculator(), new EmergencyFundCalculator(), null,
                new PendingChanges());
    }

    @Test
    void recordsEveryToolCallInOneRequestInOrder() {
        ScriptedModel model = new ScriptedModel();
        // Same wiring as AiConfig.
        ChatClient client = ChatClient.builder(model)
                .defaultTools((Object[]) ToolCallRecorder.recordingCallbacks(tools())).build();

        ToolCallRecorder.start();
        String reply;
        List<ToolCallRecorder.ToolCall> calls;
        try {
            reply = client.prompt().user("question").call().content();
        } finally {
            calls = ToolCallRecorder.finish();
        }

        assertEquals("done", reply);
        assertEquals(List.of("calculateEmi", "calculateLumpsum", "calculateSip"),
                calls.stream().map(ToolCallRecorder.ToolCall::tool).toList());
        assertInstanceOf(LoanCalculator.EmiResult.class, calls.get(0).result());
        assertEquals(8678.23, ((LoanCalculator.EmiResult) calls.get(0).result()).emi().doubleValue(), 0.01);
        // Each call carries the model's own arguments, not a neighbour's.
        assertTrue(calls.get(0).arguments().contains("\"tenureMonths\":240"));
        assertTrue(calls.get(1).arguments().contains("\"amount\":100000"));
        assertTrue(calls.get(2).arguments().contains("\"monthlyAmount\":10000"));

        // The tool loop really ran: the model saw both tool responses before the final answer.
        assertEquals(3, model.prompts.size());
        assertTrue(model.prompts.get(1).stream().anyMatch(m -> m instanceof ToolResponseMessage t
                && t.getResponses().size() == 2));
    }

    @Test
    void finishClearsStateBetweenRequests() {
        ToolCallRecorder.start();
        ToolCallRecorder.record("x", 1);
        List<ToolCallRecorder.ToolCall> first = ToolCallRecorder.finish();
        assertEquals(1, first.size());
        assertEquals("{}", first.get(0).arguments()); // called directly, not through a callback
        assertEquals(0, ToolCallRecorder.finish().size());
        ToolCallRecorder.record("y", 2); // outside a request: ignored, not leaked into the next one
        ToolCallRecorder.start();
        assertEquals(0, ToolCallRecorder.finish().size());
    }
}
