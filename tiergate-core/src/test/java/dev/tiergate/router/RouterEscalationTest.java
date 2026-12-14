package dev.tiergate.router;

import static dev.tiergate.router.ScriptedClient.answer;
import static dev.tiergate.router.ScriptedClient.answering;
import static dev.tiergate.router.ScriptedClient.error;
import static dev.tiergate.router.ScriptedClient.hang;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Task;
import dev.tiergate.model.TaskType;
import dev.tiergate.model.Tier;
import dev.tiergate.router.RoutingResult.Failed;
import dev.tiergate.router.RoutingResult.Reason;
import dev.tiergate.router.RoutingResult.Routed;
import dev.tiergate.validate.RegexValidator;
import dev.tiergate.validate.ValidatorRegistry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class RouterEscalationTest {

    private static final ValidatorRegistry VALIDATORS = ValidatorRegistry.builder()
            .register("yes", RegexValidator.matches("YES"))
            .build();
    private static final Task TASK = new Task("t1", TaskType.FREE_TEXT, "answer YES", Sensitivity.PUBLIC, "yes");

    private static RoutingResult route(RouterConfig config, Task task) {
        try (var router = new Router(config, VALIDATORS)) {
            return router.route(task);
        }
    }

    private static RouterConfig threeTiers(ModelClient local, ModelClient mid, ModelClient large) {
        return RouterConfig.builder().tier(Tier.LOCAL, local).tier(Tier.MID, mid).tier(Tier.LARGE, large).build();
    }

    private static List<String> trail(RoutingResult result) {
        return result.attempts().stream().map(a -> a.tier() + "#" + a.tryNumber() + " " + a.reason()).toList();
    }

    @Test
    void stopsAtCheapestTierThatPasses() {
        var local = answering("YES");
        var mid = answering("YES");
        var large = answering("YES");

        RoutingResult result = route(threeTiers(local, mid, large), TASK);

        Routed routed = assertInstanceOf(Routed.class, result);
        assertEquals(Tier.LOCAL, routed.tier());
        assertEquals(1, routed.attempts().size());
        assertEquals(0, mid.calls() + large.calls());
    }

    @Test
    void escalatesOneTierAtATimeAndRecordsWhy() {
        var local = answering("no");
        var mid = answering("maybe");
        var large = answering("YES");

        RoutingResult result = route(threeTiers(local, mid, large), TASK);

        Routed routed = assertInstanceOf(Routed.class, result);
        assertEquals(Tier.LARGE, routed.tier());
        assertEquals("YES", routed.completion().text());
        assertEquals(List.of(
                "LOCAL#1 validation failed: output does not match /YES/",
                "MID#1 validation failed: output does not match /YES/",
                "LARGE#1 ok"), trail(result));
        assertEquals(List.of(1, 1, 1), List.of(local.calls(), mid.calls(), large.calls()));
    }

    @Test
    void validationFailureDoesNotRetrySameTier() {
        var local = answering("no");
        var mid = answering("YES");
        RouterConfig config = RouterConfig.builder()
                .tier(Tier.LOCAL, local, TierSettings.of(3, Duration.ofSeconds(5)))
                .tier(Tier.MID, mid)
                .build();

        route(config, TASK);

        assertEquals(1, local.calls());
    }

    @Test
    void callErrorRetriesSameTierThenSucceeds() {
        var local = ScriptedClient.of(error("HTTP 503"), answer("YES"));
        var mid = answering("YES");
        RouterConfig config = RouterConfig.builder()
                .tier(Tier.LOCAL, local, TierSettings.of(1, Duration.ofSeconds(5)))
                .tier(Tier.MID, mid)
                .build();

        RoutingResult result = route(config, TASK);

        assertEquals(Tier.LOCAL, assertInstanceOf(Routed.class, result).tier());
        assertEquals(List.of("LOCAL#1 call failed: HTTP 503", "LOCAL#2 ok"), trail(result));
        assertEquals(0, mid.calls());
    }

    @Test
    void errorsExhaustRetriesThenEscalate() {
        var local = ScriptedClient.of(error("HTTP 500"));
        var mid = answering("YES");
        RouterConfig config = RouterConfig.builder()
                .tier(Tier.LOCAL, local, TierSettings.of(2, Duration.ofSeconds(5)))
                .tier(Tier.MID, mid)
                .build();

        RoutingResult result = route(config, TASK);

        assertEquals(Tier.MID, assertInstanceOf(Routed.class, result).tier());
        assertEquals(3, local.calls());
    }

    @Test
    void unknownExceptionsAreRecordedByTypeOnly() {
        ModelClient leaky = prompt -> {
            throw new IllegalStateException("server echoed: " + prompt);
        };
        RouterConfig config = RouterConfig.builder().tier(Tier.LOCAL, leaky).tier(Tier.MID, answering("YES")).build();

        RoutingResult result = route(config, TASK);

        assertEquals("call failed: IllegalStateException", result.attempts().getFirst().reason());
    }

    @Test
    void timeoutAbandonsCallAndEscalates() {
        var local = ScriptedClient.of(hang());
        var mid = answering("YES");
        RouterConfig config = RouterConfig.builder()
                .tier(Tier.LOCAL, local, TierSettings.of(0, Duration.ofMillis(100)))
                .tier(Tier.MID, mid)
                .build();

        long start = System.nanoTime();
        RoutingResult result = route(config, TASK);
        long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

        assertInstanceOf(Attempt.TimedOut.class, result.attempts().getFirst());
        assertEquals(Tier.MID, assertInstanceOf(Routed.class, result).tier());
        assertTrue(elapsedMs < 5_000, "router waited for the hung call: " + elapsedMs + " ms");
    }

    @Test
    void allTiersFailingGivesFailedResultWithFullTrail() {
        RoutingResult result = route(threeTiers(answering("a"), answering("b"), answering("c")), TASK);

        Failed failed = assertInstanceOf(Failed.class, result);
        assertEquals(Reason.ALL_TIERS_FAILED, failed.reason());
        assertEquals(3, failed.attempts().size());
        var ex = assertThrows(RoutingResult.RoutingException.class, failed::orThrow);
        assertTrue(ex.getMessage().contains("LARGE#1 validation failed"), ex.getMessage());
        assertTrue(!ex.getMessage().contains(TASK.prompt()), "prompt must not appear in the message");
    }

    @Test
    void maxAttemptsCapsTotalCalls() {
        var local = ScriptedClient.of(error("HTTP 500"));
        var mid = answering("YES");
        RouterConfig config = RouterConfig.builder()
                .tier(Tier.LOCAL, local, TierSettings.of(5, Duration.ofSeconds(5)))
                .tier(Tier.MID, mid)
                .maxAttempts(2)
                .build();

        RoutingResult result = route(config, TASK);

        assertEquals(Reason.MAX_ATTEMPTS_REACHED, assertInstanceOf(Failed.class, result).reason());
        assertEquals(2, local.calls());
        assertEquals(0, mid.calls());
    }

    @Test
    void skipsTiersWithNoClient() {
        var local = answering("no");
        var large = answering("YES");
        RouterConfig config = RouterConfig.builder().tier(Tier.LOCAL, local).tier(Tier.LARGE, large).build();

        RoutingResult result = route(config, TASK);

        assertEquals(List.of(Tier.LOCAL, Tier.LARGE), result.attempts().stream().map(Attempt::tier).toList());
    }

    @Test
    void validatorExceptionCountsAsRejection() {
        var registry = ValidatorRegistry.builder()
                .register("boom", out -> {
                    throw new IllegalStateException("bug");
                })
                .build();
        var task = new Task("t2", TaskType.FREE_TEXT, "p", Sensitivity.PUBLIC, "boom");
        try (var router = new Router(RouterConfig.builder().tier(Tier.LOCAL, answering("x")).build(), registry)) {
            Attempt a = router.route(task).attempts().getFirst();
            assertEquals("validation failed: validator threw IllegalStateException", a.reason());
        }
    }

    @Test
    void unknownValidatorFailsBeforeAnyCall() {
        var local = answering("YES");
        var task = new Task("t3", TaskType.FREE_TEXT, "p", Sensitivity.PUBLIC, "nope");
        try (var router = new Router(RouterConfig.builder().tier(Tier.LOCAL, local).build(), VALIDATORS)) {
            assertThrows(IllegalArgumentException.class, () -> router.route(task));
        }
        assertEquals(0, local.calls());
    }
}
