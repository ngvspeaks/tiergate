package dev.tiergate.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelCallException;
import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Task;
import dev.tiergate.model.TaskType;
import dev.tiergate.model.Tier;
import dev.tiergate.router.Router;
import dev.tiergate.router.RouterConfig;
import dev.tiergate.router.RoutingResult;
import dev.tiergate.validate.RegexValidator;
import dev.tiergate.validate.ValidatorRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs against an in-process HTTP stub on 127.0.0.1. No network access. */
class OpenAiCompatibleClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PROMPT = "summarise the Q3 board minutes for project Falcon";
    // Assembled from parts; not a real key.
    private static final String FAKE_KEY = "test-" + "key-" + "0123456789";
    private static final UnaryOperator<String> ENV = Map.of("TIERGATE_TEST_KEY", FAKE_KEY)::get;

    private static final String OK_BODY = """
            {"id":"x","choices":[{"index":0,"message":{"role":"assistant","content":"YES"}}],
             "usage":{"prompt_tokens":12,"completion_tokens":3,"total_tokens":15}}""";

    private HttpServer server;
    private final AtomicReference<Recorded> lastRequest = new AtomicReference<>();
    private volatile Responder responder = ex -> respond(ex, 200, OK_BODY);

    private record Recorded(String method, String authorization, String contentType, String body) {
    }

    @FunctionalInterface
    private interface Responder {
        void handle(HttpExchange exchange) throws IOException;
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/chat/completions", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastRequest.set(new Recorded(ex.getRequestMethod(),
                    ex.getRequestHeaders().getFirst("Authorization"),
                    ex.getRequestHeaders().getFirst("Content-Type"), body));
            try {
                responder.handle(ex);
            } finally {
                ex.close();
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
    }

    private URI endpoint() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions");
    }

    private ClientConfig config(Optional<String> keyVar) {
        return new ClientConfig(endpoint(), "test-model", keyVar,
                Duration.ofSeconds(2), Duration.ofSeconds(5), Optional.empty());
    }

    private OpenAiCompatibleClient client(Optional<String> keyVar) {
        ClientConfig c = config(keyVar);
        return new OpenAiCompatibleClient(c, ENV,
                HttpClient.newBuilder().connectTimeout(c.connectTimeout()).build());
    }

    // ------------------------------------------------------------ happy path

    @Test
    void sendsChatRequestAndParsesAnswerAndUsage() throws Exception {
        Completion c = client(Optional.of("TIERGATE_TEST_KEY")).complete(PROMPT);

        assertEquals(new Completion("YES", 12, 3), c);
        Recorded req = lastRequest.get();
        assertEquals("POST", req.method());
        assertEquals("Bearer " + FAKE_KEY, req.authorization());
        assertEquals("application/json", req.contentType());

        JsonNode body = MAPPER.readTree(req.body());
        assertEquals("test-model", body.get("model").asText());
        assertEquals("user", body.at("/messages/0/role").asText());
        assertEquals(PROMPT, body.at("/messages/0/content").asText());
        assertEquals(0, body.get("temperature").asInt());
        assertFalse(body.get("stream").asBoolean());
        assertFalse(body.has("max_tokens"));
    }

    @Test
    void sendsMaxTokensWhenConfigured() throws Exception {
        ClientConfig c = config(Optional.empty()).withMaxOutputTokens(256);
        new OpenAiCompatibleClient(c, ENV, HttpClient.newHttpClient()).complete(PROMPT);
        assertEquals(256, MAPPER.readTree(lastRequest.get().body()).get("max_tokens").asInt());
    }

    @Test
    void sendsNoAuthorizationHeaderWithoutKey() {
        client(Optional.empty()).complete(PROMPT);
        assertNull(lastRequest.get().authorization());
    }

    @Test
    void estimatesTokensWhenServerOmitsUsage() {
        responder = ex -> respond(ex, 200, """
                {"choices":[{"message":{"role":"assistant","content":"abcdefgh"}}]}""");
        Completion c = client(Optional.empty()).complete(PROMPT);
        assertEquals((PROMPT.length() + 3) / 4, c.inputTokens());
        assertEquals(2, c.outputTokens());
    }

    // ------------------------------------------------------------ failures are safe to log

    @Test
    void httpErrorReportsStatusButNotTheBody() {
        responder = ex -> respond(ex, 500, "{\"error\":\"bad input: " + PROMPT + "\"}");
        var e = assertThrows(ModelCallException.class, () -> client(Optional.empty()).complete(PROMPT));
        assertEquals("HTTP 500 from 127.0.0.1", e.getMessage());
    }

    @Test
    void rateLimitIsACallError() {
        responder = ex -> respond(ex, 429, "{}");
        var e = assertThrows(ModelCallException.class, () -> client(Optional.empty()).complete(PROMPT));
        assertTrue(e.getMessage().startsWith("HTTP 429"));
    }

    @Test
    void defaultClientDoesNotFollowRedirects() {
        responder = ex -> {
            ex.getResponseHeaders().add("Location", endpoint().toString());
            ex.sendResponseHeaders(302, -1);
        };
        var e = assertThrows(ModelCallException.class,
                () -> new OpenAiCompatibleClient(config(Optional.empty())).complete(PROMPT));
        assertEquals("HTTP 302 from 127.0.0.1", e.getMessage());
    }

    @Test
    void malformedOrEmptyResponsesAreCallErrors() {
        responder = ex -> respond(ex, 200, "not json " + PROMPT);
        var e1 = assertThrows(ModelCallException.class, () -> client(Optional.empty()).complete(PROMPT));
        assertEquals("unparseable response from 127.0.0.1", e1.getMessage());

        responder = ex -> respond(ex, 200, "{\"choices\":[]}");
        var e2 = assertThrows(ModelCallException.class, () -> client(Optional.empty()).complete(PROMPT));
        assertEquals("response from 127.0.0.1 has no message content", e2.getMessage());
    }

    @Test
    void slowServerTimesOut() {
        responder = ex -> {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(ex, 200, OK_BODY);
        };
        ClientConfig c = config(Optional.empty()).withRequestTimeout(Duration.ofMillis(200));
        var e = assertThrows(ModelCallException.class,
                () -> new OpenAiCompatibleClient(c, ENV, HttpClient.newHttpClient()).complete(PROMPT));
        assertEquals("request to 127.0.0.1 timed out", e.getMessage());
    }

    @Test
    void connectionRefusedIsACallError() {
        URI closed = endpoint();
        server.stop(0);
        ClientConfig c = new ClientConfig(closed, "m", Optional.empty(),
                Duration.ofSeconds(1), Duration.ofSeconds(2), Optional.empty());
        var e = assertThrows(ModelCallException.class,
                () -> new OpenAiCompatibleClient(c, ENV, HttpClient.newHttpClient()).complete(PROMPT));
        assertTrue(e.getMessage().startsWith("I/O error calling 127.0.0.1"), e.getMessage());
        assertFalse(e.getMessage().contains(PROMPT));
    }

    // ------------------------------------------------------------ key handling and transport

    @Test
    void missingKeyFailsAtConstructionNamingOnlyTheVariable() {
        var e = assertThrows(IllegalStateException.class,
                () -> new OpenAiCompatibleClient(config(Optional.of("NOT_SET_VAR")), ENV, HttpClient.newHttpClient()));
        assertEquals("environment variable NOT_SET_VAR is not set", e.getMessage());
    }

    @Test
    void blankKeyCountsAsMissing() {
        UnaryOperator<String> blankEnv = Map.of("BLANK", "   ")::get;
        assertThrows(IllegalStateException.class,
                () -> new OpenAiCompatibleClient(config(Optional.of("BLANK")), blankEnv, HttpClient.newHttpClient()));
    }

    @Test
    void rejectsInvalidConfig() {
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.ollama(" "));
        assertThrows(IllegalArgumentException.class, () -> new ClientConfig(URI.create("file:///tmp/x"), "m",
                Optional.empty(), Duration.ofSeconds(1), Duration.ofSeconds(1), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new ClientConfig(URI.create("ftp://localhost/x"), "m",
                Optional.empty(), Duration.ofSeconds(1), Duration.ofSeconds(1), Optional.empty()));
    }

    @Test
    void negativeOrMissingUsageFieldsAreEstimated() {
        responder = ex -> respond(ex, 200, """
                {"choices":[{"message":{"content":"abcd"}}],"usage":{"prompt_tokens":-5,"completion_tokens":"x"}}""");
        Completion c = client(Optional.empty()).complete(PROMPT);
        assertEquals((PROMPT.length() + 3) / 4, c.inputTokens());
        assertEquals(1, c.outputTokens());
    }

    @Test
    void toStringNeverContainsTheKey() {
        String s = client(Optional.of("TIERGATE_TEST_KEY")).toString();
        assertFalse(s.contains(FAKE_KEY), s);
        assertTrue(s.contains("env:TIERGATE_TEST_KEY"), s);
    }

    @Test
    void plainHttpIsOnlyAllowedToLoopback() {
        assertDoesNotThrow(() -> ClientConfig.ollama("llama3.2"));
        assertTrue(ClientConfig.ollama("m").isLoopback());
        assertDoesNotThrow(() -> new ClientConfig(URI.create("http://[::1]:11434/v1/chat/completions"), "m",
                Optional.empty(), Duration.ofSeconds(1), Duration.ofSeconds(1), Optional.empty()));
        assertDoesNotThrow(() -> ClientConfig.hosted(URI.create("https://api.example.com/v1/chat/completions"),
                "m", "KEY"));

        assertThrows(IllegalArgumentException.class, () -> ClientConfig.hosted(
                URI.create("http://api.example.com/v1/chat/completions"), "m", "KEY"));
        assertThrows(IllegalArgumentException.class, () -> new ClientConfig(
                URI.create("http://192.168.1.20:11434/v1/chat/completions"), "m", Optional.empty(),
                Duration.ofSeconds(1), Duration.ofSeconds(1), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new ClientConfig(
                URI.create("http://localhost.example.com/v1/chat/completions"), "m", Optional.empty(),
                Duration.ofSeconds(1), Duration.ofSeconds(1), Optional.empty()));
        assertFalse(ClientConfig.hosted(URI.create("https://api.example.com/x"), "m", "K").isLoopback());
    }

    @Test
    void reportsRemoteUnlessLoopback() {
        assertFalse(client(Optional.empty()).isRemote());
        var hosted = new OpenAiCompatibleClient(
                ClientConfig.hosted(URI.create("https://api.example.com/v1/chat/completions"), "m", "TIERGATE_TEST_KEY"),
                ENV, HttpClient.newHttpClient());
        assertTrue(hosted.isRemote());
    }

    @Test
    void remoteClientCannotBeWiredToLocalTier() {
        var hosted = new OpenAiCompatibleClient(
                ClientConfig.hosted(URI.create("https://api.example.com/v1/chat/completions"), "m", "TIERGATE_TEST_KEY"),
                ENV, HttpClient.newHttpClient());
        var e = assertThrows(IllegalArgumentException.class, () -> RouterConfig.builder().tier(Tier.LOCAL, hosted));
        assertFalse(e.getMessage().contains(FAKE_KEY), e.getMessage());
        assertDoesNotThrow(() -> RouterConfig.builder().tier(Tier.MID, hosted).tier(Tier.LARGE, hosted));
    }

    // ------------------------------------------------------------ end to end with the router

    @Test
    void routesThroughRouterAgainstStub() {
        var task = new Task("e2e", TaskType.FREE_TEXT, PROMPT, Sensitivity.SENSITIVE, "yes");
        var validators = ValidatorRegistry.builder().register("yes", RegexValidator.matches("YES")).build();
        var config = RouterConfig.builder().tier(Tier.LOCAL, client(Optional.empty())).build();

        try (var router = new Router(config, validators)) {
            RoutingResult result = router.route(task);
            var routed = assertInstanceOf(RoutingResult.Routed.class, result);
            assertEquals(Tier.LOCAL, routed.tier());
            assertEquals(15, routed.completion().inputTokens() + routed.completion().outputTokens());
        }
    }
}
