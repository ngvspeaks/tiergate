package dev.tiergate.router;

import static dev.tiergate.router.ScriptedClient.answering;
import static dev.tiergate.router.ScriptedClient.error;
import static dev.tiergate.router.ScriptedClient.hang;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Task;
import dev.tiergate.model.TaskType;
import dev.tiergate.model.Tier;
import dev.tiergate.router.RoutingResult.Failed;
import dev.tiergate.router.RoutingResult.Reason;
import dev.tiergate.validate.RegexValidator;
import dev.tiergate.validate.ValidatorRegistry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A SENSITIVE task must never reach a hosted client, whatever happens on LOCAL.
 *
 * <p>The router runs calls on another thread and turns exceptions into failed attempts,
 * so throwing from the forbidden client would not fail the test by itself. Each forbidden
 * client therefore also counts its calls, and every test checks the count is zero.
 */
class SensitiveNeverHostedTest {

    private static final ValidatorRegistry VALIDATORS = ValidatorRegistry.builder()
            .register("yes", RegexValidator.matches("YES"))
            .build();
    private static final Task SENSITIVE =
            new Task("s1", TaskType.FREE_TEXT, "salary data for employee 42", Sensitivity.SENSITIVE, "yes");

    private final ForbiddenClient mid = new ForbiddenClient(Tier.MID);
    private final ForbiddenClient large = new ForbiddenClient(Tier.LARGE);

    private static final class ForbiddenClient implements ModelClient {
        private final Tier tier;
        private final AtomicInteger calls = new AtomicInteger();

        ForbiddenClient(Tier tier) {
            this.tier = tier;
        }

        @Override
        public Completion complete(String prompt) {
            calls.incrementAndGet();
            return fail("SENSITIVE prompt was sent to hosted tier " + tier);
        }
    }

    @AfterEach
    void hostedClientsWereNeverCalled() {
        assertEquals(0, mid.calls.get(), "MID client was called");
        assertEquals(0, large.calls.get(), "LARGE client was called");
    }

    private RoutingResult routeWithLocal(ModelClient local, TierSettings localSettings) {
        RouterConfig config = RouterConfig.builder()
                .tier(Tier.LOCAL, local, localSettings)
                .tier(Tier.MID, mid)
                .tier(Tier.LARGE, large)
                .maxAttempts(10)
                .build();
        try (var router = new Router(config, VALIDATORS)) {
            return router.route(SENSITIVE);
        }
    }

    @Test
    void passesOnLocal() {
        RoutingResult result = routeWithLocal(answering("YES"), TierSettings.DEFAULT);
        assertEquals(Tier.LOCAL, assertInstanceOf(RoutingResult.Routed.class, result).tier());
    }

    @Test
    void validationFailureOnLocalIsAnErrorNotAnEscalation() {
        RoutingResult result = routeWithLocal(answering("no"), TierSettings.DEFAULT);

        Failed failed = assertInstanceOf(Failed.class, result);
        assertEquals(Reason.SENSITIVE_LOCAL_FAILED, failed.reason());
        assertEquals(1, failed.attempts().size());
        assertThrows(RoutingResult.RoutingException.class, failed::orThrow);
    }

    @Test
    void repeatedCallErrorsOnLocalDoNotEscalate() {
        RoutingResult result = routeWithLocal(ScriptedClient.of(error("connection refused")),
                TierSettings.of(3, Duration.ofSeconds(5)));

        Failed failed = assertInstanceOf(Failed.class, result);
        assertEquals(Reason.SENSITIVE_LOCAL_FAILED, failed.reason());
        assertEquals(4, failed.attempts().size());
    }

    @Test
    void timeoutOnLocalDoesNotEscalate() {
        RoutingResult result = routeWithLocal(ScriptedClient.of(hang()), TierSettings.of(0, Duration.ofMillis(100)));

        assertEquals(Reason.SENSITIVE_LOCAL_FAILED, assertInstanceOf(Failed.class, result).reason());
    }

    @Test
    void noLocalTierConfiguredMeansNoCallsAtAll() {
        RouterConfig config = RouterConfig.builder().tier(Tier.MID, mid).tier(Tier.LARGE, large).build();
        try (var router = new Router(config, VALIDATORS)) {
            Failed failed = assertInstanceOf(Failed.class, router.route(SENSITIVE));
            assertEquals(Reason.NO_ALLOWED_TIER, failed.reason());
            assertEquals(0, failed.attempts().size());
        }
    }

    @Test
    void failureDescriptionDoesNotContainThePrompt() {
        Failed failed = (Failed) routeWithLocal(answering("no"), TierSettings.DEFAULT);
        assertEquals(-1, failed.describe().indexOf(SENSITIVE.prompt()));
    }
}
