package dev.tiergate.server.api;

import static dev.tiergate.server.api.ApiClient.task;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.bench.BenchCase;
import dev.tiergate.bench.BenchTasks;
import dev.tiergate.model.Tier;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** The HTTP API over the fake profile: three fake tiers with skills 1, 2 and 3. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles("fake")
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class TaskApiTest {

    @LocalServerPort
    private int port;

    private ApiClient api;

    @BeforeEach
    void client() {
        api = new ApiClient(port);
    }

    private static BenchCase benchCase(String id) {
        return BenchTasks.all().stream().filter(c -> c.task().id().equals(id)).findFirst().orElseThrow();
    }

    private ApiClient.Response post(BenchCase c) {
        return api.postJson("/v1/tasks", Map.of("id", c.task().id(), "type", c.task().type().name(),
                "prompt", c.task().prompt(), "sensitivity", c.task().sensitivity().name(),
                "validatorId", c.task().validatorId()));
    }

    @Test
    void everyBenchTaskGetsTheStatusAndTierTheBenchExpects() {
        for (BenchCase c : BenchTasks.all()) {
            ApiClient.Response res = post(c);
            JsonNode body = res.json();
            String id = c.task().id();
            assertEquals(id, body.get("taskId").asString());
            boolean routable = c.difficulty() <= (c.task().isSensitive() ? BenchTasks.LOCAL_SKILL : BenchTasks.LARGE_SKILL);
            if (routable) {
                assertEquals(200, res.status(), id);
                assertEquals("ROUTED", body.get("status").asString(), id);
                assertEquals(Tier.values()[c.difficulty() - 1].name(), body.get("tier").asString(), id);
                assertEquals(c.goodAnswer(), body.get("answer").asString(), id);
                assertFalse(body.has("failureReason"), id);
            } else {
                assertEquals(422, res.status(), id);
                assertEquals("FAILED", body.get("status").asString(), id);
                assertFalse(body.has("answer"), id);
                assertFalse(body.has("tier"), id);
                assertEquals(c.task().isSensitive() ? "SENSITIVE_LOCAL_FAILED" : "ALL_TIERS_FAILED",
                        body.get("failureReason").asString(), id);
            }
            if (c.task().isSensitive()) {
                body.get("attempts").forEach(a -> assertEquals("LOCAL", a.get("tier").asString(), id));
            }
            assertFalse(res.body().contains(c.task().prompt()), id + ": the prompt must never be echoed");
        }
    }

    @Test
    void escalationShowsEveryAttemptWithCostsThatAddUp() {
        BenchCase c = BenchTasks.publicCases().stream()
                .filter(b -> b.difficulty() == BenchTasks.LARGE_SKILL).findFirst().orElseThrow();
        JsonNode body = post(c).json();

        List<String> trail = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (JsonNode a : body.get("attempts")) {
            trail.add(a.get("tier").asString() + "#" + a.get("tryNumber").asInt() + " " + a.get("outcome").asString());
            sum = sum.add(new BigDecimal(a.get("cost").asString()));
            assertTrue(a.get("inputTokens").asInt() > 0);
        }
        assertEquals(List.of("LOCAL#1 REJECTED", "MID#1 REJECTED", "LARGE#1 PASSED"), trail);
        assertEquals(0, sum.compareTo(new BigDecimal(body.get("cost").asString())));
        assertTrue(body.get("cost").isString(), "money is a decimal string, not a float");
    }

    @Test
    void generatesAnIdWhenNoneIsGiven() {
        BenchCase c = benchCase(BenchTasks.publicCases().getFirst().task().id());
        JsonNode body = api.postJson("/v1/tasks",
                task(null, c.task().prompt(), "PUBLIC", c.task().validatorId())).json();
        UUID.fromString(body.get("taskId").asString());
    }

    @Test
    void invalidFieldsAreAllReportedWithoutEchoingValues() {
        String secret = "PROMPT-MARKER-" + UUID.randomUUID();
        ApiClient.Response res = api.postJson("/v1/tasks",
                task("bad id\nINJECTED", secret, null, "no-such-validator-" + secret));

        assertEquals(400, res.status());
        JsonNode body = res.json();
        assertEquals(400, body.get("status").asInt());
        List<String> fields = new ArrayList<>();
        body.get("errors").forEach(e -> fields.add(e.get("field").asString()));
        assertEquals(List.of("id", "sensitivity", "validatorId"), fields);
        assertFalse(res.body().contains(secret));
        assertFalse(res.body().contains("INJECTED"));
    }

    @Test
    void missingOrOversizedPromptIsRejected() {
        ApiClient.Response missing = api.postJson("/v1/tasks", task(null, null, "PUBLIC", "sentiment"));
        assertEquals(400, missing.status());
        assertEquals("prompt", missing.json().get("errors").get(0).get("field").asString());

        String big = "x".repeat(TaskRequest.MAX_PROMPT_CHARS + 1);
        ApiClient.Response oversized = api.postJson("/v1/tasks", task(null, big, "PUBLIC", "sentiment"));
        assertEquals(400, oversized.status());
        assertTrue(oversized.json().get("errors").get(0).get("message").asString().contains("longer than"));
    }

    @Test
    void anUnknownEnumNamesTheAllowedValuesButNotTheValueSent() {
        ApiClient.Response res = api.postJson("/v1/tasks", task(null, "hi", "TOP-SECRET-VALUE", "sentiment"));

        assertEquals(400, res.status());
        JsonNode error = res.json().get("errors").get(0);
        assertEquals("sensitivity", error.get("field").asString());
        assertEquals("must be one of PUBLIC, SENSITIVE", error.get("message").asString());
        assertFalse(res.body().contains("TOP-SECRET-VALUE"), res.body());
    }

    @Test
    void malformedJsonGetsAGenericMessage() {
        ApiClient.Response res = api.post("/v1/tasks", "{\"prompt\": \"SECRET-IN-BROKEN-JSON");

        assertEquals(400, res.status());
        assertEquals("The request body is not valid JSON.", res.json().get("detail").asString());
        assertFalse(res.body().contains("SECRET-IN-BROKEN-JSON"), res.body());
    }

    @Test
    void listsConfiguredValidatorsSorted() {
        List<String> ids = new ArrayList<>();
        api.get("/v1/validators").json().get("validators").forEach(v -> ids.add(v.asString()));
        assertEquals(List.of("account", "compiles", "contact", "employee", "invoice", "java", "no-secrets",
                "sentiment", "ticket"), ids);
    }

    @Test
    void ledgerSummaryMatchesTheBenchOverHttp() {
        BenchTasks.all().forEach(this::post);
        JsonNode s = api.get("/v1/ledger/summary").json();

        assertEquals(BenchTasks.all().size(), s.get("tasks").asInt());
        // Bench cascade row (PUBLIC only): 44 calls = LOCAL 24, MID 14, LARGE 6.
        // The 6 SENSITIVE tasks add one LOCAL call each.
        assertEquals(44 + 6, s.get("calls").asInt());
        assertEquals(24 + 6, s.get("callsByTier").get("LOCAL").asInt());
        assertEquals(14, s.get("callsByTier").get("MID").asInt());
        assertEquals(6, s.get("callsByTier").get("LARGE").asInt());
        // The API returns exact amounts; the bench table rounds them to 6 decimals ($0.007383, $0.019955).
        assertEquals("0.0073825", s.get("publicCost").asString());
        assertEquals("0.007383", new BigDecimal(s.get("publicCost").asString())
                .setScale(6, java.math.RoundingMode.HALF_UP).toPlainString());
        assertEquals("0.019955", new BigDecimal(s.get("largeOnlyEstimate").asString())
                .setScale(6, java.math.RoundingMode.HALF_UP).toPlainString());
        assertEquals("63.00", s.get("savingsPercent").asString());
        assertEquals("0", s.get("sensitiveCost").asString());
    }

    @Test
    void ledgerEntriesAreTheMostRecentCallsAndCarryNoText() {
        BenchCase first = BenchTasks.publicCases().get(0);
        BenchCase second = BenchTasks.publicCases().get(1);
        post(first);
        post(second);

        JsonNode entries = api.get("/v1/ledger/entries?limit=1").json().get("entries");
        assertEquals(1, entries.size());
        assertEquals(second.task().id(), entries.get(0).get("taskId").asString());
        assertFalse(entries.get(0).has("prompt"));
        assertFalse(entries.get(0).has("answer"));

        assertEquals(400, api.get("/v1/ledger/entries?limit=abc").status());
        assertFalse(api.get("/v1/ledger/entries?limit=abc").body().contains("abc"));
        assertTrue(api.get("/v1/ledger/entries?limit=0").json().get("entries").size() <= 1);
    }
}
