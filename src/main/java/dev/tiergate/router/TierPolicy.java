package dev.tiergate.router;

import dev.tiergate.model.Task;
import dev.tiergate.model.Tier;
import java.util.Collection;
import java.util.List;

/**
 * Decides which tiers a task may use.
 *
 * <p>SENSITIVE tasks may only use tiers that are not hosted, which today means LOCAL.
 * The rule keys on {@link Tier#isHosted()}, not on tier order, so a new hosted tier
 * is excluded automatically.
 */
public final class TierPolicy {

    /** Tiers the task may use, cheapest first, limited to those that are configured. */
    public List<Tier> allowedTiers(Task task, Collection<Tier> configured) {
        return configured.stream()
                .sorted()
                .filter(tier -> isAllowed(task, tier))
                .toList();
    }

    public boolean isAllowed(Task task, Tier tier) {
        return !(task.isSensitive() && tier.isHosted());
    }

    /**
     * Last check before a call is made.
     *
     * @throws PolicyViolationException if the task may not use this tier
     */
    public void checkAllowed(Task task, Tier tier) {
        if (!isAllowed(task, tier)) {
            throw new PolicyViolationException(
                    "task %s is SENSITIVE and may not be sent to hosted tier %s".formatted(task.id(), tier));
        }
    }
}
