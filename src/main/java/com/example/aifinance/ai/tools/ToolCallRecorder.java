package com.example.aifinance.ai.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

/**
 * Collects every tool call made while answering one chat message: the tool name, the raw JSON
 * arguments the model sent, and the Java result. The UI shows them next to the model's explanation.
 *
 * <p>Uses a ThreadLocal because Spring AI 2.0 executes tool calls synchronously on the calling thread
 * for a blocking .call() (ToolCallingAdvisor.adviseCall loops on the caller; only the streaming path
 * hops to boundedElastic). ToolCallRecorderTest runs the real tool loop and fails if that changes.
 */
public final class ToolCallRecorder {

    public record ToolCall(String tool, String arguments, Object result) {
    }

    private static final ThreadLocal<List<ToolCall>> CALLS = new ThreadLocal<>();
    private static final ThreadLocal<String> PENDING_ARGUMENTS = new ThreadLocal<>();

    private ToolCallRecorder() {
    }

    public static void start() {
        CALLS.set(new ArrayList<>());
        PENDING_ARGUMENTS.remove();
    }

    static <T> T record(String tool, T result) {
        String arguments = PENDING_ARGUMENTS.get();
        PENDING_ARGUMENTS.remove();
        List<ToolCall> calls = CALLS.get();
        if (calls != null) {
            calls.add(new ToolCall(tool, arguments == null ? "{}" : arguments, result));
        }
        return result;
    }

    public static List<ToolCall> finish() {
        List<ToolCall> calls = CALLS.get();
        CALLS.remove();
        PENDING_ARGUMENTS.remove();
        return calls == null ? List.of() : List.copyOf(calls);
    }

    /** The tool callbacks for {@code toolObjects}, each wrapped so its arguments are recorded. */
    public static ToolCallback[] recordingCallbacks(Object... toolObjects) {
        return Arrays.stream(ToolCallbacks.from(toolObjects)).map(Recording::new).toArray(ToolCallback[]::new);
    }

    /** Remembers the model's raw arguments so the tool's record(...) call can attach them. */
    private record Recording(ToolCallback delegate) implements ToolCallback {

        @Override
        public ToolDefinition getToolDefinition() {
            return delegate.getToolDefinition();
        }

        @Override
        public ToolMetadata getToolMetadata() {
            return delegate.getToolMetadata();
        }

        @Override
        public String call(String toolInput) {
            return call(toolInput, null);
        }

        @Override
        public String call(String toolInput, @Nullable ToolContext toolContext) {
            PENDING_ARGUMENTS.set(toolInput);
            try {
                return delegate.call(toolInput, toolContext);
            } finally {
                PENDING_ARGUMENTS.remove();
            }
        }
    }
}
