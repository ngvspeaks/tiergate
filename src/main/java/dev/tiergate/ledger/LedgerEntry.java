package dev.tiergate.ledger;

import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Tier;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Objects;

/**
 * One model call. Contains no prompt or output text, only metadata that is safe to keep.
 *
 * @param taskId       the task this call served
 * @param sensitivity  the task's sensitivity
 * @param tier         tier called
 * @param tryNumber    1 for the first call on this tier, 2 for the first retry, ...
 * @param outcome      how the call ended
 * @param reason       validator verdict or error reason; "ok" if it passed
 * @param inputTokens  billed input tokens (0 if the call produced no answer)
 * @param outputTokens billed output tokens (0 if the call produced no answer)
 * @param cost         exact cost at the tier's prices
 * @param latency      wall time of the call, including validation
 */
public record LedgerEntry(
        String taskId,
        Sensitivity sensitivity,
        Tier tier,
        int tryNumber,
        Outcome outcome,
        String reason,
        int inputTokens,
        int outputTokens,
        BigDecimal cost,
        Duration latency) {

    public enum Outcome {
        PASSED, REJECTED, ERRORED, TIMED_OUT;

        /** True if the model produced an answer, so the call is billed. */
        public boolean billed() {
            return this == PASSED || this == REJECTED;
        }
    }

    public LedgerEntry {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(sensitivity, "sensitivity");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(cost, "cost");
        Objects.requireNonNull(latency, "latency");
    }
}
