package dev.tiergate.router;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.ledger.Ledger;
import dev.tiergate.ledger.LedgerSummary;
import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelCallException;
import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Task;
import dev.tiergate.model.TaskType;
import dev.tiergate.model.Tier;
import dev.tiergate.model.TierConfig;
import dev.tiergate.validate.RegexValidator;
import dev.tiergate.validate.ValidatorRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Edge cases: odd client behaviour, interruption, and concurrent use. */
class RouterRobustnessTest {

    private static final ValidatorRegistry VALIDATORS = ValidatorRegistry.builder()
            .register("yes", RegexValidator.matches("YES"))
            .build();

    private static Task task(String id) {
        return new Task(id, TaskType.FREE_TEXT, "prompt " + id, Sensitivity.PUBLIC, "yes");
    }

    private static RoutingResult routeOnce(ModelClient local) {
        RouterConfig config = RouterConfig.builder()
                .tier(Tier.LOCAL, local)
                .tier(Tier.MID, p -> new Completion("YES", 1, 1))
                .build();
        try (var router = new Router(config, VALIDATORS)) {
            return router.route(task("t"));
        }
    }

    @Test
    void nullCompletionIsAnErroredAttempt() {
        RoutingResult r = routeOnce(p -> null);
        assertEquals("call failed: client returned null", r.attempts().getFirst().reason());
        assertEquals(Tier.MID, assertInstanceOf(RoutingResult.Routed.class, r).tier());
    }

    @Test
    void modelCallExceptionWithoutMessageFallsBackToTypeName() {
        RoutingResult r = routeOnce(p -> {
            throw new ModelCallException(null);
        });
        assertEquals("call failed: ModelCallException", r.attempts().getFirst().reason());
    }

    @Test
    void errorThrownByClientIsContained() {
        RoutingResult r = routeOnce(p -> {
            throw new OutOfMemoryError("simulated");
        });
        assertEquals("call failed: OutOfMemoryError", r.attempts().getFirst().reason());
    }

    @Test
    void interruptedCallerGetsExceptionAndKeepsInterruptFlag() {
        ModelClient slow = p -> {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Completion("YES", 1, 1);
        };
        try (var router = new Router(RouterConfig.builder().tier(Tier.LOCAL, slow).build(), VALIDATORS)) {
            Thread.currentThread().interrupt();
            try {
                var e = assertThrows(IllegalStateException.class, () -> router.route(task("i")));
                assertTrue(e.getMessage().contains("interrupted"));
                assertTrue(Thread.currentThread().isInterrupted(), "interrupt flag must be restored");
            } finally {
                Thread.interrupted(); // clear so other tests are unaffected
            }
        }
    }

    @Test
    void failedDescribeWithNoAttempts() {
        var failed = new RoutingResult.Failed(task("n"), RoutingResult.Reason.NO_ALLOWED_TIER, List.of());
        assertEquals("task n failed (NO_ALLOWED_TIER): no attempts", failed.describe());
        assertEquals(failed, assertThrows(RoutingResult.RoutingException.class, failed::orThrow).result());
    }

    @Test
    void routerAndLedgerAreSafeToShareAcrossThreads() throws Exception {
        // LOCAL passes tasks with an even number and fails odd ones, which then pass on MID.
        ModelClient local = p -> new Completion(Integer.parseInt(p.substring(p.lastIndexOf('-') + 1)) % 2 == 0
                ? "YES" : "no", 10, 1);
        ModelClient mid = p -> new Completion("YES", 10, 1);
        RouterConfig config = RouterConfig.builder().tier(Tier.LOCAL, local).tier(Tier.MID, mid).build();
        Ledger ledger = new Ledger(List.of(
                TierConfig.of(Tier.LOCAL, "0", "0"),
                TierConfig.of(Tier.MID, "1", "1"),
                TierConfig.of(Tier.LARGE, "10", "10")));
        int n = 200;

        List<Future<RoutingResult>> futures = new ArrayList<>();
        try (var router = new Router(config, VALIDATORS);
             ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < n; i++) {
                Task t = task("c-" + i);
                futures.add(pool.submit(() -> {
                    RoutingResult r = router.route(t);
                    ledger.record(r);
                    return r;
                }));
            }
            for (Future<RoutingResult> f : futures) {
                RoutingResult r = f.get();
                int i = Integer.parseInt(r.task().id().substring(2));
                Tier expected = i % 2 == 0 ? Tier.LOCAL : Tier.MID;
                assertEquals(expected, assertInstanceOf(RoutingResult.Routed.class, r).tier(), r.task().id());
            }
        }

        LedgerSummary s = ledger.summary();
        assertEquals(n, s.tasks());
        assertEquals(n, s.tasksPassed());
        assertEquals(n + n / 2, s.calls());
        // 100 MID calls of (10 in, 1 out) at 1 per 1k = 100 * 0.011
        assertEquals(0, new java.math.BigDecimal("1.1").compareTo(s.totalCost()));
    }

    @Test
    void timeoutIsMeasuredNotAssumed() {
        ModelClient hang = p -> {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        };
        RouterConfig config = RouterConfig.builder()
                .tier(Tier.LOCAL, hang, TierSettings.of(0, Duration.ofMillis(50)))
                .build();
        try (var router = new Router(config, VALIDATORS)) {
            Attempt a = router.route(task("slow")).attempts().getFirst();
            assertInstanceOf(Attempt.TimedOut.class, a);
            assertTrue(a.latency().compareTo(Duration.ofMillis(50)) >= 0, a.latency().toString());
        }
    }
}
