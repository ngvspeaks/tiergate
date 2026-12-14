package dev.tiergate.router;

import java.time.Duration;
import java.util.Objects;

/**
 * Per-tier call behaviour.
 *
 * @param maxRetries extra attempts on the same tier after a call error or timeout;
 *                   a validation failure never retries, it escalates
 * @param timeout    longest wait for one call
 */
public record TierSettings(int maxRetries, Duration timeout) {

    public static final TierSettings DEFAULT = new TierSettings(0, Duration.ofSeconds(30));

    public TierSettings {
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be >= 0");
        }
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public static TierSettings of(int maxRetries, Duration timeout) {
        return new TierSettings(maxRetries, timeout);
    }

    /** Calls allowed on this tier: the first try plus retries. */
    public int maxCalls() {
        return 1 + maxRetries;
    }
}
