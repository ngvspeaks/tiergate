package dev.tiergate.ledger;

import dev.tiergate.ledger.LedgerEntry.Outcome;
import dev.tiergate.model.Completion;
import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Tier;
import dev.tiergate.model.TierConfig;
import dev.tiergate.router.Attempt;
import dev.tiergate.router.RoutingResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory record of every model call and its cost. Thread-safe.
 *
 * <p>Calls that produced no answer (errors, timeouts) are recorded with zero tokens and
 * zero cost. Some hosted APIs do bill failed or abandoned requests; that cost is not seen here.
 */
public final class Ledger {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** All calls for one routed task, kept together so per-task figures are exact. */
    private record TaskRecord(String taskId, Sensitivity sensitivity, boolean passed, List<LedgerEntry> entries) {
    }

    private final Map<Tier, TierConfig> pricing;
    private final List<TaskRecord> records = new ArrayList<>();

    /**
     * @param prices one {@link TierConfig} per tier; LARGE is required for the comparison
     */
    public Ledger(Collection<TierConfig> prices) {
        Map<Tier, TierConfig> map = new EnumMap<>(Tier.class);
        for (TierConfig c : prices) {
            if (map.put(c.tier(), c) != null) {
                throw new IllegalArgumentException("duplicate pricing for " + c.tier());
            }
        }
        if (!map.containsKey(Tier.LARGE)) {
            throw new IllegalArgumentException("pricing for LARGE is required");
        }
        this.pricing = map;
    }

    /** Records every attempt of a routed task and returns the entries added, in attempt order. */
    public List<LedgerEntry> record(RoutingResult result) {
        List<LedgerEntry> entries = result.attempts().stream()
                .map(a -> toEntry(result, a))
                .toList();
        var record = new TaskRecord(result.task().id(), result.task().sensitivity(),
                result instanceof RoutingResult.Routed, entries);
        synchronized (records) {
            records.add(record);
        }
        return entries;
    }

    /** Every call recorded so far, in order. */
    public List<LedgerEntry> entries() {
        synchronized (records) {
            return records.stream().flatMap(r -> r.entries().stream()).toList();
        }
    }

    public LedgerSummary summary() {
        List<TaskRecord> snapshot;
        synchronized (records) {
            snapshot = List.copyOf(records);
        }
        TierConfig large = pricing.get(Tier.LARGE);
        Map<Tier, Integer> callsByTier = new EnumMap<>(Tier.class);
        BigDecimal sensitiveCost = BigDecimal.ZERO;
        BigDecimal publicCost = BigDecimal.ZERO;
        BigDecimal largeOnly = BigDecimal.ZERO;
        int calls = 0;
        int passed = 0;

        for (TaskRecord r : snapshot) {
            if (r.passed()) {
                passed++;
            }
            BigDecimal taskCost = BigDecimal.ZERO;
            for (LedgerEntry e : r.entries()) {
                calls++;
                callsByTier.merge(e.tier(), 1, Integer::sum);
                taskCost = taskCost.add(e.cost());
            }
            if (r.sensitivity() == Sensitivity.SENSITIVE) {
                sensitiveCost = sensitiveCost.add(taskCost);
            } else {
                publicCost = publicCost.add(taskCost);
                largeOnly = largeOnly.add(finalBilledCall(r)
                        .map(e -> large.cost(e.inputTokens(), e.outputTokens()))
                        .orElse(BigDecimal.ZERO));
            }
        }
        return new LedgerSummary(snapshot.size(), passed, calls, callsByTier,
                sensitiveCost.add(publicCost), sensitiveCost, publicCost, largeOnly,
                savingsPercent(largeOnly, publicCost));
    }

    /** {@code (baseline - actual) / baseline * 100}, 2 decimals, half-up; 0 when the baseline is 0. */
    public static BigDecimal savingsPercent(BigDecimal baseline, BigDecimal actual) {
        if (baseline.signum() == 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        return baseline.subtract(actual)
                .multiply(HUNDRED)
                .divide(baseline, 2, RoundingMode.HALF_UP);
    }

    /** The accepted answer, or the last answer if none was accepted. */
    private static Optional<LedgerEntry> finalBilledCall(TaskRecord r) {
        return r.entries().reversed().stream()
                .filter(e -> e.outcome().billed())
                .findFirst();
    }

    private LedgerEntry toEntry(RoutingResult result, Attempt attempt) {
        var task = result.task();
        return switch (attempt) {
            case Attempt.Passed p -> billed(task.id(), task.sensitivity(), p, Outcome.PASSED, p.completion());
            case Attempt.Rejected r -> billed(task.id(), task.sensitivity(), r, Outcome.REJECTED, r.completion());
            case Attempt.Errored e -> unbilled(task.id(), task.sensitivity(), e, Outcome.ERRORED);
            case Attempt.TimedOut t -> unbilled(task.id(), task.sensitivity(), t, Outcome.TIMED_OUT);
        };
    }

    private LedgerEntry billed(String taskId, Sensitivity s, Attempt a, Outcome outcome, Completion c) {
        return new LedgerEntry(taskId, s, a.tier(), a.tryNumber(), outcome, a.reason(),
                c.inputTokens(), c.outputTokens(), priceFor(a.tier()).cost(c), a.latency());
    }

    private static LedgerEntry unbilled(String taskId, Sensitivity s, Attempt a, Outcome outcome) {
        return new LedgerEntry(taskId, s, a.tier(), a.tryNumber(), outcome, a.reason(),
                0, 0, BigDecimal.ZERO, a.latency());
    }

    private TierConfig priceFor(Tier tier) {
        TierConfig c = pricing.get(tier);
        if (c == null) {
            throw new IllegalStateException("no pricing configured for tier " + tier);
        }
        return c;
    }
}
