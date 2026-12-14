package dev.tiergate.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.tiergate.bench.BenchCase;
import dev.tiergate.bench.BenchTasks;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs the live demo end to end against a stub that speaks Ollama's API on 127.0.0.1.
 * The stub answers like the bench fakes: model "tiny" has skill 1, "medium" 2, "big" 3.
 */
class LiveDemoTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<String, Integer> SKILL = Map.of("tiny", 1, "medium", 2, "big", 3);
    private static final Map<String, BenchCase> BY_PROMPT = BenchTasks.all().stream()
            .collect(Collectors.toMap(c -> c.task().prompt(), Function.identity()));

    private record Call(String model, String taskId, boolean sensitive) {
    }

    private HttpServer server;
    private final ConcurrentLinkedQueue<Call> calls = new ConcurrentLinkedQueue<>();
    private volatile List<String> installedModels = List.of("tiny:latest", "medium:latest", "big:latest");

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/api/tags", ex -> {
            ObjectNode root = MAPPER.createObjectNode();
            var models = root.putArray("models");
            installedModels.forEach(m -> models.addObject().put("name", m));
            respond(ex, 200, MAPPER.writeValueAsString(root));
        });
        server.createContext("/v1/chat/completions", ex -> {
            JsonNode req = MAPPER.readTree(ex.getRequestBody());
            String model = req.path("model").asText();
            String prompt = req.at("/messages/0/content").asText();
            BenchCase c = BY_PROMPT.get(prompt);
            calls.add(new Call(model, c.task().id(), c.task().isSensitive()));
            String answer = SKILL.get(model) >= c.difficulty() ? c.goodAnswer() : c.badAnswer();
            ObjectNode res = MAPPER.createObjectNode();
            res.putArray("choices").addObject().putObject("message").put("role", "assistant").put("content", answer);
            res.putObject("usage").put("prompt_tokens", prompt.length() / 4).put("completion_tokens", answer.length() / 4);
            respond(ex, 200, MAPPER.writeValueAsString(res));
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    private String endpointArg() {
        return "--endpoint=http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
    }

    private record Run(int exit, String out, String err) {
    }

    private static Run run(String... args) {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int exit = LiveDemo.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Run(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------ end to end

    @Test
    void cascadeOverThreeLocalModels() {
        Run r = run(endpointArg(), "--local=tiny", "--mid=medium", "--large=big");

        assertEquals(LiveDemo.OK, r.exit(), r.err());
        // Default tasks: inv-01 d1, inv-04 d3, con-02 d2, code-01 d1, code-07 d3, sent-02 d2, hr-01 d1, hr-03 d2
        assertTrue(r.out().contains("inv-01    PUBLIC    -> LOCAL"), r.out());
        assertTrue(r.out().contains("con-02    PUBLIC    -> MID"), r.out());
        assertTrue(r.out().contains("inv-04    PUBLIC    -> LARGE"), r.out());
        assertTrue(r.out().contains("hr-01     SENSITIVE -> LOCAL"), r.out());
        assertTrue(r.out().contains("hr-03     SENSITIVE -> FAILED SENSITIVE_LOCAL_FAILED"), r.out());
        assertTrue(r.out().contains("passed 7/8 tasks, 14 calls (LOCAL 8, MID 4, LARGE 2)"), r.out());
        assertTrue(r.out().contains("calls to hosted tiers for SENSITIVE tasks: 0"), r.out());
    }

    @Test
    void sensitivePromptsOnlyEverReachTheLocalModel() {
        run(endpointArg(), "--local=tiny", "--mid=medium", "--large=big", "--tasks=all");

        List<Call> sensitive = calls.stream().filter(Call::sensitive).toList();
        assertEquals(BenchTasks.sensitiveCases().size(), sensitive.size());
        sensitive.forEach(c -> assertEquals("tiny", c.model(), c.taskId() + " was sent to " + c.model()));
    }

    @Test
    void neverPrintsPrompts() {
        Run r = run(endpointArg(), "--local=tiny", "--mid=medium", "--large=big", "--tasks=all");
        String all = r.out() + r.err();
        for (BenchCase c : BenchTasks.all()) {
            for (String line : c.task().prompt().lines().filter(l -> l.strip().length() > 8).toList()) {
                assertFalse(all.contains(line), "prompt of " + c.task().id() + " was printed: " + line);
            }
        }
    }

    @Test
    void showAnswersAddsAnswersButStillNoPrompts() {
        // Answers can legitimately repeat data from the prompt (an extracted email, say),
        // so here only the instruction text, which no answer contains, is checked.
        Run r = run(endpointArg(), "--local=tiny", "--mid=medium", "--large=big", "--tasks=all", "--show-answers");
        String all = r.out() + r.err();
        for (BenchCase c : BenchTasks.all()) {
            String instruction = c.task().prompt().lines().findFirst().orElseThrow();
            assertFalse(all.contains(instruction), "prompt of " + c.task().id() + " was printed");
        }
    }

    @Test
    void answersOnlyWithFlag() {
        String answer = "\"vendor\":\"Northwind Paper Co.\"";
        assertFalse(run(endpointArg(), "--local=tiny", "--tasks=inv-01").out().contains(answer));
        assertTrue(run(endpointArg(), "--local=tiny", "--tasks=inv-01", "--show-answers").out().contains(answer));
    }

    @Test
    void localOnlyRunExplainsHowToAddTiers() {
        Run r = run(endpointArg(), "--local=tiny", "--tasks=inv-01,con-02");
        assertEquals(LiveDemo.OK, r.exit());
        assertTrue(r.out().contains("LOCAL only: add --mid=MODEL"), r.out());
        assertTrue(r.out().contains("con-02    PUBLIC    -> FAILED ALL_TIERS_FAILED"), r.out());
    }

    // ------------------------------------------------------------ preflight

    @Test
    void warnsAboutModelsThatAreNotPulled() {
        installedModels = List.of("tiny:latest");
        Run r = run(endpointArg(), "--local=tiny", "--mid=medium", "--tasks=inv-01");
        assertTrue(r.out().contains("warning: model 'medium' is not pulled. Run: ollama pull medium"), r.out());
        assertFalse(r.out().contains("model 'tiny'"), r.out());
    }

    @Test
    void unreachableServerExitsWithHint() {
        String arg = endpointArg();
        server.stop(0);
        Run r = run(arg, "--local=tiny");
        assertEquals(LiveDemo.SERVER_UNREACHABLE, r.exit());
        assertTrue(r.err().contains("ollama serve"), r.err());
    }

    // ------------------------------------------------------------ bad configuration

    @Test
    void remoteEndpointCannotBeTheLocalTier() {
        Run r = run("--endpoint=https://api.example.com/v1/chat/completions", "--local=m");
        assertEquals(LiveDemo.USAGE, r.exit());
        assertTrue(r.err().contains("tier LOCAL must stay on this machine"), r.err());
    }

    @Test
    void plainHttpToRemoteHostIsRefused() {
        Run r = run(endpointArg(), "--mid=m", "--mid-endpoint=http://api.example.com/v1/chat/completions");
        assertEquals(LiveDemo.USAGE, r.exit());
        assertTrue(r.err().contains("must use https"), r.err());
    }

    @Test
    void missingKeyVariableIsNamed() {
        String var = "TIERGATE_DEMO_TEST_KEY_THAT_IS_NOT_SET";
        Run r = run(endpointArg(), "--mid=m", "--mid-endpoint=https://api.example.com/v1/chat/completions",
                "--mid-key-env=" + var);
        assertEquals(LiveDemo.USAGE, r.exit());
        assertTrue(r.err().contains("environment variable " + var + " is not set"), r.err());
    }

    @Test
    void unknownTaskIdListsKnownIds() {
        Run r = run(endpointArg(), "--tasks=nope");
        assertEquals(LiveDemo.USAGE, r.exit());
        assertTrue(r.err().contains("unknown task id 'nope'") && r.err().contains("inv-01"), r.err());
    }

    @Test
    void helpPrintsUsage() {
        Run r = run("--help");
        assertEquals(LiveDemo.OK, r.exit());
        assertTrue(r.out().startsWith("Usage: LiveDemo"));
        assertTrue(calls.isEmpty());
    }
}
