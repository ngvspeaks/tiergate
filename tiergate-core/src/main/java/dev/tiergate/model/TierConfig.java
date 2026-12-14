package dev.tiergate.model;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Pricing for one tier. Prices are in a single currency unit (for example USD) per 1,000 tokens.
 * Money is {@link BigDecimal} so cost sums are exact.
 *
 * @param tier                the tier these prices apply to
 * @param inputPricePer1k     price per 1,000 input tokens
 * @param outputPricePer1k    price per 1,000 output tokens
 */
public record TierConfig(Tier tier, BigDecimal inputPricePer1k, BigDecimal outputPricePer1k) {

    public TierConfig {
        Objects.requireNonNull(tier, "tier");
        requireNonNegative(inputPricePer1k, "inputPricePer1k");
        requireNonNegative(outputPricePer1k, "outputPricePer1k");
    }

    /** Convenience factory taking prices as decimal strings, e.g. {@code "0.0005"}. */
    public static TierConfig of(Tier tier, String inputPricePer1k, String outputPricePer1k) {
        return new TierConfig(tier, new BigDecimal(inputPricePer1k), new BigDecimal(outputPricePer1k));
    }

    /** Exact cost of a call with the given token counts. */
    public BigDecimal cost(int inputTokens, int outputTokens) {
        if (inputTokens < 0 || outputTokens < 0) {
            throw new IllegalArgumentException("token counts must be non-negative");
        }
        BigDecimal in = inputPricePer1k.multiply(BigDecimal.valueOf(inputTokens));
        BigDecimal out = outputPricePer1k.multiply(BigDecimal.valueOf(outputTokens));
        return in.add(out).movePointLeft(3);
    }

    /** Exact cost of a completion. */
    public BigDecimal cost(Completion completion) {
        return cost(completion.inputTokens(), completion.outputTokens());
    }

    private static void requireNonNegative(BigDecimal value, String name) {
        Objects.requireNonNull(value, name);
        if (value.signum() < 0) {
            throw new IllegalArgumentException(name + " must be non-negative");
        }
    }
}
