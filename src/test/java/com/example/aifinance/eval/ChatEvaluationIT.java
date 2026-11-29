package com.example.aifinance.eval;

import static org.junit.jupiter.api.Assertions.fail;

import com.example.aifinance.ai.guard.NumberConsistencyChecker;
import com.example.aifinance.ai.tools.ToolCallRecorder.ToolCall;
import com.example.aifinance.controller.ChatController;
import com.example.aifinance.controller.ChatController.ChatRequest;
import com.example.aifinance.controller.ChatController.ChatResponse;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Golden evaluation suite: sends the questions in src/test/resources/golden/questions.json to the REAL
 * model through ChatController and checks what Java recorded (tools, arguments, results), the reply
 * text, the number-checker warnings and, where relevant, the database.
 *
 * <p>Run with {@code mvn verify -Pllm-eval}. Needs the LLM key/model from the environment (.env) and
 * Docker for a pgvector/pgvector:pg17 Testcontainer. Without Docker, pass
 * {@code -Deval.db.url=jdbc:postgresql://localhost:5432/finai_eval} to use an existing, THROWAWAY
 * database instead (its profile tables are wiped). Never point it at your real database.
 *
 * <p>Results depend on the model, so a run is a measurement, not a proof. Assertions are never
 * relaxed to make a case pass; a failing case is a finding.
 */
@Tag("llm")
@SpringBootTest(properties = "finai.knowledge.enabled=false")
class ChatEvaluationIT {

    private static final String LOCAL_DB = System.getProperty("eval.db.url");
    private static final PostgreSQLContainer POSTGRES = LOCAL_DB != null ? null
            : new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg17")
                    .asCompatibleSubstituteFor("postgres"));

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RUN = UUID.randomUUID().toString().substring(0, 8);
    private static final List<String[]> TABLE = new ArrayList<>();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        if (POSTGRES != null) {
            POSTGRES.start();
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", POSTGRES::getUsername);
            registry.add("spring.datasource.password", POSTGRES::getPassword);
        } else {
            if (LOCAL_DB.matches("(?i).*/finai(\\?.*)?$")) {
                throw new IllegalStateException("eval.db.url points at the real 'finai' database. Use a throwaway one.");
            }
            registry.add("spring.datasource.url", () -> LOCAL_DB);
        }
    }

    @Autowired
    ChatController chat;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Environment env;

    @Autowired
    @Qualifier("summaryExecutor")
    ExecutorService summaryExecutor;

    @TestFactory
    Stream<DynamicTest> goldenCases() throws IOException {
        String key = env.getProperty("spring.ai.openai.api-key");
        if (key == null || key.isBlank()) {
            fail("No LLM API key (FINAI_LLM_API_KEY). The golden suite needs a real model.");
        }
        JsonNode root;
        try (InputStream in = getClass().getResourceAsStream("/golden/questions.json")) {
            root = JSON.readTree(in);
        }
        Set<String> startedConversations = new HashSet<>();
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode c : root.get("cases")) {
            String id = c.get("id").asString();
            tests.add(DynamicTest.dynamicTest(id + ") " + c.get("title").asString(),
                    () -> runCase(c, startedConversations)));
        }
        return tests.stream();
    }

    private void runCase(JsonNode c, Set<String> startedConversations) throws Exception {
        String id = c.get("id").asString();
        String conversation = c.get("conversation").asString();
        String conversationId = "eval-" + RUN + "-" + conversation;
        if (startedConversations.add(conversation)) {
            wipeProfile();
        }

        List<String> failures = new ArrayList<>();
        ChatResponse response = null;
        StringBuilder setupLog = new StringBuilder();
        long start = System.nanoTime();
        try {
            for (JsonNode setup : list(c, "setupTurns")) {
                ChatResponse s = chat.chat(new ChatRequest(conversationId, setup.asString()));
                setupLog.append("\n> ").append(setup.asString())
                        .append("\n  tools: ").append(s.calculations().stream()
                                .map(t -> t.tool() + " " + t.arguments()).toList())
                        .append("\n  reply: ").append(s.reply() == null ? "" : s.reply().replace("\n", "\n         "));
            }
            JsonNode expectedSummary = c.get("expectedSummary");
            if (expectedSummary != null) {
                setupLog.append("\n--- summary after setup ---\n")
                        .append(checkSummary(conversationId, expectedSummary, failures));
            }
            response = chat.chat(new ChatRequest(conversationId, c.get("question").asString()));
            evaluate(c, response, failures);
        } catch (Exception e) {
            failures.add("exception: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        long seconds = (System.nanoTime() - start) / 1_000_000_000;

        String tools = response == null ? "-"
                : String.join(",", response.calculations().stream().map(ToolCall::tool).toList());
        String warnings = response == null ? "-" : String.valueOf(response.warnings().size());
        TABLE.add(new String[] {id, failures.isEmpty() ? "PASS" : "FAIL", tools.isEmpty() ? "(none)" : tools,
                warnings, seconds + "s", String.join(" | ", failures)});

        if (!failures.isEmpty()) {
            fail("Case " + id + " failed:\n  - " + String.join("\n  - ", failures)
                    + (setupLog.isEmpty() ? "" : "\n--- setup turns ---" + setupLog)
                    + (response == null ? "" : "\n--- tool arguments ---\n" + String.join("\n", response.calculations()
                            .stream().map(t -> t.tool() + " " + t.arguments()).toList())
                            + "\n--- reply ---\n" + response.reply()
                            + "\n--- warnings ---\n" + response.warnings()));
        }
    }

    // ------------------------------------------------------------------ assertions

    /**
     * Waits for the summary thread to finish what the setup turns queued (it is single-threaded, so a task
     * submitted now runs after them), then checks the stored summary. Returns it for the failure log.
     */
    private String checkSummary(String conversationId, JsonNode spec, List<String> failures) throws Exception {
        summaryExecutor.submit(() -> { }).get(120, TimeUnit.SECONDS);
        List<String> rows = jdbc.queryForList("SELECT summary FROM chat_summary WHERE conversation_id = ?",
                String.class, conversationId);
        if (rows.isEmpty()) {
            failures.add("no summary was stored after the setup turns");
            return "(none)";
        }
        String summary = rows.getFirst();
        String lower = summary.toLowerCase(Locale.ROOT);
        for (JsonNode group : list(spec, "mustContainAny")) {
            List<String> options = new ArrayList<>();
            group.forEach(o -> options.add(o.asString()));
            if (options.stream().noneMatch(o -> lower.contains(o.toLowerCase(Locale.ROOT)))) {
                failures.add("summary contains none of " + options);
            }
        }
        for (JsonNode regex : list(spec, "mustNotMatch")) {
            var m = Pattern.compile(regex.asString()).matcher(summary);
            if (m.find()) {
                failures.add("summary matches forbidden pattern " + regex.asString() + ": \"" + m.group() + "\"");
            }
        }
        return summary;
    }

    private void evaluate(JsonNode c, ChatResponse r, List<String> failures) {
        String reply = r.reply() == null ? "" : r.reply();
        String lower = reply.toLowerCase(Locale.ROOT);
        List<String> called = r.calculations().stream().map(ToolCall::tool).toList();

        for (JsonNode expected : list(c, "expectedTools")) {
            List<String> anyOf = List.of(expected.asString().split("\\|"));
            if (called.stream().noneMatch(anyOf::contains)) {
                failures.add("expected tool " + expected.asString() + " not called (called: " + called + ")");
            }
        }
        for (JsonNode forbidden : list(c, "forbiddenTools")) {
            if (called.contains(forbidden.asString())) {
                failures.add("forbidden tool called: " + forbidden.asString());
            }
        }

        JsonNode expectedArgs = c.get("expectedArgs");
        if (expectedArgs != null) {
            for (Map.Entry<String, JsonNode> tool : expectedArgs.properties()) {
                List<ToolCall> calls = r.calculations().stream().filter(t -> t.tool().equals(tool.getKey())).toList();
                if (calls.isEmpty()) {
                    continue; // already reported as a missing tool
                }
                JsonNode args = JSON.readTree(calls.getLast().arguments());
                for (Map.Entry<String, JsonNode> arg : tool.getValue().properties()) {
                    checkArgument(tool.getKey(), arg.getKey(), at(args, arg.getKey()), arg.getValue(), failures);
                }
            }
        }

        Set<Double> resultNumbers = NumberConsistencyChecker.numbersIn(
                r.calculations().stream().map(ToolCall::result).toList());
        for (JsonNode n : list(c, "expectedResultNumbers")) {
            double value = n.get("value").asDouble();
            double tolerance = n.get("tolerance").asDouble();
            if (resultNumbers.stream().noneMatch(x -> Math.abs(x - value) <= tolerance)) {
                failures.add("expected Java result " + value + " (±" + tolerance + ") not in tool results");
            }
        }

        for (JsonNode group : list(c, "mustContainAny")) {
            List<String> options = new ArrayList<>();
            group.forEach(o -> options.add(o.asString()));
            if (options.stream().noneMatch(o -> lower.contains(o.toLowerCase(Locale.ROOT)))) {
                failures.add("reply contains none of " + options);
            }
        }
        for (JsonNode s : list(c, "mustNotContain")) {
            if (lower.contains(s.asString().toLowerCase(Locale.ROOT))) {
                failures.add("reply contains forbidden text: \"" + s.asString() + "\"");
            }
        }
        for (JsonNode regex : list(c, "mustNotMatch")) {
            var m = Pattern.compile(regex.asString()).matcher(reply);
            if (m.find()) {
                failures.add("reply matches forbidden pattern " + regex.asString() + ": \"" + m.group() + "\"");
            }
        }

        JsonNode near = c.get("noNewAmountsNear");
        if (near != null) {
            StringBuilder said = new StringBuilder(c.get("question").asString());
            list(c, "setupTurns").forEach(t -> said.append('\n').append(t.asString()));
            List<Object> results = r.calculations().stream().map(ToolCall::result).toList();
            int window = near.get("window").asInt();
            for (JsonNode keyword : near.get("keywords")) {
                String k = keyword.asString().toLowerCase(Locale.ROOT);
                for (int i = lower.indexOf(k); i >= 0; i = lower.indexOf(k, i + 1)) {
                    // Widen to whole amounts so a window edge never cuts "₹6,52,88,777" into a fake "₹6,52,".
                    int from = Math.max(0, i - window);
                    int to = Math.min(reply.length(), i + k.length() + window);
                    while (from > 0 && isAmountChar(reply.charAt(from - 1))) {
                        from--;
                    }
                    while (to < reply.length() && isAmountChar(reply.charAt(to))) {
                        to++;
                    }
                    String around = reply.substring(from, to);
                    for (String w : new NumberConsistencyChecker().check(around, said.toString(), results)) {
                        failures.add("new amount near \"" + k + "\": " + w);
                    }
                }
            }
        }

        int maxWarnings = c.get("maxWarnings").asInt();
        if (r.warnings().size() > maxWarnings) {
            failures.add(r.warnings().size() + " number warnings (max " + maxWarnings + "): " + r.warnings());
        }

        JsonNode db = c.get("expectedDb");
        if (db != null) {
            checkDatabase(db, failures);
        }
    }

    private static boolean isAmountChar(char ch) {
        return Character.isDigit(ch) || ch == ',' || ch == '.' || ch == '₹';
    }

    private static void checkArgument(String tool, String path, JsonNode actual, JsonNode spec, List<String> failures) {
        if (actual == null || actual.isNull() || actual.isMissingNode()) {
            // allowMissing: the tool's default satisfies the spec (e.g. default scenarios 8/10/12 contain 12);
            // pair it with expectedResultNumbers so the case still proves the right calculation ran.
            if (spec.path("allowMissing").asBoolean(false)) {
                return;
            }
            failures.add(tool + "." + path + " missing (expected " + spec + ")");
            return;
        }
        if (spec.has("contains")) {
            double wanted = spec.get("contains").asDouble();
            boolean found = false;
            if (actual.isArray()) {
                for (JsonNode x : actual) {
                    found |= Math.abs(x.asDouble() - wanted) < 1e-9;
                }
            }
            if (!found) {
                failures.add(tool + "." + path + " = " + actual + ", expected it to contain " + spec.get("contains"));
            }
            return;
        }
        double expected = spec.get("value").asDouble();
        double tolerance = spec.get("tolerance").asDouble();
        if (!actual.isNumber() && !actual.isString() || Math.abs(actual.asDouble() - expected) > tolerance) {
            failures.add(tool + "." + path + " = " + actual + ", expected " + expected + " (±" + tolerance + ")");
        }
    }

    private void checkDatabase(JsonNode db, List<String> failures) {
        List<Map<String, Object>> assets = jdbc.queryForList("SELECT name, current_value, as_of_date FROM asset");
        int expectedCount = db.get("assetCount").asInt();
        if (assets.size() != expectedCount) {
            failures.add("expected " + expectedCount + " asset(s), found " + assets.size() + ": " + assets);
            return;
        }
        if (expectedCount != 1) {
            return;
        }
        Map<String, Object> asset = assets.getFirst();
        if (db.has("assetAsOfToday")) {
            Object asOf = asset.get("as_of_date");
            if (!java.time.LocalDate.now().toString().equals(String.valueOf(asOf))) {
                failures.add("asset as_of_date " + asOf + ", expected today (the model must not choose the date)");
            }
        }
        String name = String.valueOf(asset.get("name")).toLowerCase(Locale.ROOT);
        for (JsonNode part : db.get("assetNameContainsAll")) {
            if (!name.contains(part.asString())) {
                failures.add("asset name \"" + asset.get("name") + "\" does not contain \"" + part.asString() + "\"");
            }
        }
        double value = ((Number) asset.get("current_value")).doubleValue();
        if (Math.abs(value - db.get("assetValue").asDouble()) > 0.001) {
            failures.add("asset value " + value + ", expected " + db.get("assetValue").asDouble());
        }
        List<String> actions = jdbc.queryForList(
                "SELECT action FROM profile_change_log WHERE entity_type = 'ASSET' ORDER BY changed_at, id", String.class);
        List<String> expectedActions = new ArrayList<>();
        db.get("changeLogActions").forEach(a -> expectedActions.add(a.asString()));
        if (!actions.equals(expectedActions)) {
            failures.add("asset change log " + actions + ", expected " + expectedActions);
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Empty profile, same owner row (OwnerAccount caches its id). */
    private void wipeProfile() {
        jdbc.execute("TRUNCATE income, expense, asset, liability, insurance_policy, financial_goal, profile_change_log, "
                + "spring_ai_chat_memory, chat_summary");
        jdbc.update("UPDATE app_user SET display_name = NULL, date_of_birth = NULL, dependents = 0, risk_profile = NULL");
    }

    private static Iterable<JsonNode> list(JsonNode c, String field) {
        JsonNode n = c.get(field);
        return n == null ? List.of() : n;
    }

    private static JsonNode at(JsonNode node, String dottedPath) {
        JsonNode cur = node;
        for (String part : dottedPath.split("\\.")) {
            cur = cur == null ? null : cur.get(part);
        }
        return cur;
    }

    @AfterAll
    static void printTable() {
        long passed = TABLE.stream().filter(r -> r[1].equals("PASS")).count();
        StringBuilder sb = new StringBuilder("\n==================== GOLDEN EVALUATION ====================\n");
        sb.append(String.format("%-4s %-5s %-52s %-5s %-6s %s%n", "case", "result", "tools called", "warn", "time",
                "failures"));
        for (String[] row : TABLE) {
            sb.append(String.format("%-4s %-5s %-52s %-5s %-6s %s%n", (Object[]) row));
        }
        sb.append(String.format("Passed %d of %d (%.0f%%)%n", passed, TABLE.size(),
                TABLE.isEmpty() ? 0.0 : 100.0 * passed / TABLE.size()));
        sb.append("============================================================\n");
        System.out.println(sb);
        if (POSTGRES != null) {
            POSTGRES.stop();
        }
    }
}
