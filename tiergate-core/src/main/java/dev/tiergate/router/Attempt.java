package dev.tiergate.router;

import dev.tiergate.model.Completion;
import dev.tiergate.model.Tier;
import dev.tiergate.validate.Verdict;
import java.time.Duration;

/** One model call made while routing a task, and how it ended. */
public sealed interface Attempt {

    Tier tier();

    /** 1 for the first call on this tier, 2 for the first retry, and so on. */
    int tryNumber();

    Duration latency();

    /** Why this attempt did not end the routing, or "ok" if it passed. */
    String reason();

    /** The model answered and the validator accepted it. */
    record Passed(Tier tier, int tryNumber, Completion completion, Duration latency) implements Attempt {
        @Override
        public String reason() {
            return "ok";
        }
    }

    /** The model answered and the validator rejected it. Billed, but escalates. */
    record Rejected(Tier tier, int tryNumber, Completion completion, Verdict verdict, Duration latency)
            implements Attempt {
        @Override
        public String reason() {
            return "validation failed: " + verdict.reason();
        }
    }

    /** The call threw. {@code error} is safe to log; see {@code ModelCallException}. */
    record Errored(Tier tier, int tryNumber, String error, Duration latency) implements Attempt {
        @Override
        public String reason() {
            return "call failed: " + error;
        }
    }

    /** The call did not finish within the tier's timeout and was cancelled. */
    record TimedOut(Tier tier, int tryNumber, Duration latency) implements Attempt {
        @Override
        public String reason() {
            return "timed out after " + latency.toMillis() + " ms";
        }
    }
}
