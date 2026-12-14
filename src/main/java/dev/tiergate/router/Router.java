package dev.tiergate.router;

import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelCallException;
import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Task;
import dev.tiergate.model.Tier;
import dev.tiergate.router.RoutingResult.Failed;
import dev.tiergate.router.RoutingResult.Reason;
import dev.tiergate.router.RoutingResult.Routed;
import dev.tiergate.validate.Validator;
import dev.tiergate.validate.ValidatorRegistry;
import dev.tiergate.validate.Verdict;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends a task to the cheapest allowed tier, validates the answer, and escalates one tier
 * at a time on failure.
 *
 * <ul>
 *   <li>Validation failure: escalate to the next allowed tier.</li>
 *   <li>Call error or timeout: retry on the same tier up to its {@code maxRetries}, then escalate.</li>
 *   <li>The total number of calls per task never exceeds {@link RouterConfig#maxAttempts()}.</li>
 * </ul>
 *
 * <p>Calls run on virtual threads so a hung client can be abandoned at its timeout.
 * Close the router to stop any such threads.
 */
public final class Router implements AutoCloseable {

    private final RouterConfig config;
    private final ValidatorRegistry validators;
    private final TierPolicy policy;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public Router(RouterConfig config, ValidatorRegistry validators, TierPolicy policy) {
        this.config = Objects.requireNonNull(config, "config");
        this.validators = Objects.requireNonNull(validators, "validators");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    public Router(RouterConfig config, ValidatorRegistry validators) {
        this(config, validators, new TierPolicy());
    }

    /**
     * Routes one task.
     *
     * @throws IllegalArgumentException if the task's validator id is unknown (before any call)
     */
    public RoutingResult route(Task task) {
        Validator validator = validators.get(task.validatorId());
        List<Tier> tiers = policy.allowedTiers(task, config.configuredTiers());
        List<Attempt> attempts = new ArrayList<>();
        if (tiers.isEmpty()) {
            return new Failed(task, Reason.NO_ALLOWED_TIER, attempts);
        }

        for (Tier tier : tiers) {
            TierSettings settings = config.settings(tier);
            ModelClient client = config.client(tier).orElseThrow();
            for (int tryNumber = 1; tryNumber <= settings.maxCalls(); tryNumber++) {
                if (attempts.size() >= config.maxAttempts()) {
                    return new Failed(task, Reason.MAX_ATTEMPTS_REACHED, attempts);
                }
                policy.checkAllowed(task, tier);
                Attempt attempt = callOnce(task, tier, tryNumber, client, settings.timeout(), validator);
                attempts.add(attempt);
                if (attempt instanceof Attempt.Passed p) {
                    return new Routed(task, tier, p.completion(), attempts);
                }
                if (attempt instanceof Attempt.Rejected) {
                    break; // the model answered badly: escalate rather than retry
                }
                // Errored or TimedOut: retry on this tier if calls remain
            }
        }
        return new Failed(task, task.isSensitive() ? Reason.SENSITIVE_LOCAL_FAILED : Reason.ALL_TIERS_FAILED,
                attempts);
    }

    private Attempt callOnce(Task task, Tier tier, int tryNumber, ModelClient client, Duration timeout,
                             Validator validator) {
        long start = System.nanoTime();
        Future<Completion> future = executor.submit(() -> client.complete(task.prompt()));
        Completion completion;
        try {
            completion = future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            return new Attempt.TimedOut(tier, tryNumber, since(start));
        } catch (ExecutionException e) {
            return new Attempt.Errored(tier, tryNumber, safeError(e.getCause()), since(start));
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while routing task " + task.id(), e);
        }
        Duration latency = since(start);
        if (completion == null) {
            return new Attempt.Errored(tier, tryNumber, "client returned null", latency);
        }
        Verdict verdict = validate(validator, completion.text());
        return verdict.pass()
                ? new Attempt.Passed(tier, tryNumber, completion, latency)
                : new Attempt.Rejected(tier, tryNumber, completion, verdict, latency);
    }

    private static Verdict validate(Validator validator, String text) {
        try {
            return validator.validate(text);
        } catch (RuntimeException e) {
            return Verdict.fail("validator threw " + e.getClass().getSimpleName());
        }
    }

    /** Only messages that promise to be log-safe are kept; otherwise the type name. */
    private static String safeError(Throwable cause) {
        if (cause instanceof ModelCallException m && m.getMessage() != null) {
            return m.getMessage();
        }
        return cause == null ? "unknown error" : cause.getClass().getSimpleName();
    }

    private static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
