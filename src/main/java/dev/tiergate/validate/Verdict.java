package dev.tiergate.validate;

import java.util.Objects;

/**
 * Result of a validation.
 *
 * @param pass   whether the output was accepted
 * @param reason why it failed, or {@code "ok"} on success; never contains the checked output
 */
public record Verdict(boolean pass, String reason) {

    private static final Verdict PASS = new Verdict(true, "ok");

    public Verdict {
        Objects.requireNonNull(reason, "reason");
    }

    public static Verdict ok() {
        return PASS;
    }

    public static Verdict fail(String reason) {
        return new Verdict(false, reason);
    }
}
