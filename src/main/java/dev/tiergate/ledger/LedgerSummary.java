package dev.tiergate.ledger;

import dev.tiergate.model.Tier;
import java.math.BigDecimal;
import java.util.Map;

/**
 * Totals over everything recorded in a {@link Ledger}.
 *
 * @param tasks             tasks recorded
 * @param tasksPassed       tasks that ended with a validated answer
 * @param calls             model calls made, including rejected, errored and timed-out ones
 * @param callsByTier       calls per tier
 * @param totalCost         actual cost of every call, all tasks
 * @param sensitiveCost     actual cost of SENSITIVE tasks (LOCAL only)
 * @param publicCost        actual cost of PUBLIC tasks, escalations included
 * @param largeOnlyEstimate estimated cost of the PUBLIC tasks had each gone straight to LARGE:
 *                          each task's final billed call, priced at LARGE rates
 * @param savingsPercent    {@code (largeOnlyEstimate - publicCost) / largeOnlyEstimate * 100}, 2 decimals;
 *                          negative if the cascade cost more; 0 if the estimate is 0
 */
public record LedgerSummary(
        int tasks,
        int tasksPassed,
        int calls,
        Map<Tier, Integer> callsByTier,
        BigDecimal totalCost,
        BigDecimal sensitiveCost,
        BigDecimal publicCost,
        BigDecimal largeOnlyEstimate,
        BigDecimal savingsPercent) {

    public LedgerSummary {
        callsByTier = Map.copyOf(callsByTier);
    }

    /** Share of tasks with a validated answer, 0 to 1. */
    public double passRate() {
        return tasks == 0 ? 0.0 : (double) tasksPassed / tasks;
    }
}
