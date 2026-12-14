package dev.tiergate.model;

import java.util.Optional;

/**
 * Model tiers, declared cheapest first. Declaration order is the escalation order.
 */
public enum Tier {
    /** Runs on the local machine. Prompts never leave it. */
    LOCAL(false),
    /** Hosted mid-size model. */
    MID(true),
    /** Hosted large model: most capable and most expensive. */
    LARGE(true);

    private final boolean hosted;

    Tier(boolean hosted) {
        this.hosted = hosted;
    }

    /** True if a call to this tier sends the prompt off the machine. */
    public boolean isHosted() {
        return hosted;
    }

    /** The next more capable tier, or empty if this is the top tier. */
    public Optional<Tier> next() {
        Tier[] all = values();
        int i = ordinal() + 1;
        return i < all.length ? Optional.of(all[i]) : Optional.empty();
    }
}
