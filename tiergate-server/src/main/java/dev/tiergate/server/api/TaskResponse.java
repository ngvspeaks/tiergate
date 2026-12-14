package dev.tiergate.server.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.tiergate.ledger.LedgerEntry;
import dev.tiergate.model.Tier;
import dev.tiergate.router.RoutingResult;
import java.math.BigDecimal;
import java.util.List;

/**
 * Result of {@code POST /v1/tasks}. Never contains the prompt. Money is a decimal string.
 *
 * @param taskId        the caller's id, or the generated one
 * @param status        {@code ROUTED} or {@code FAILED}
 * @param tier          tier that produced the accepted answer (ROUTED only)
 * @param answer        the accepted answer (ROUTED only)
 * @param failureReason why no answer was accepted (FAILED only)
 * @param cost          total cost of every attempt for this task
 * @param attempts      every model call, in order
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TaskResponse(String taskId, Status status, Tier tier, String answer,
                           RoutingResult.Reason failureReason, String cost, List<AttemptView> attempts) {

    public enum Status { ROUTED, FAILED }

    /**
     * One model call.
     *
     * @param tier      tier called
     * @param tryNumber 1 for the first call on the tier, 2 for its first retry, ...
     * @param outcome   PASSED, REJECTED, ERRORED or TIMED_OUT
     * @param reason    validator verdict or error; never contains the prompt
     */
    public record AttemptView(Tier tier, int tryNumber, LedgerEntry.Outcome outcome, String reason,
                              int inputTokens, int outputTokens, String cost, long latencyMs) {

        static AttemptView of(LedgerEntry e) {
            return new AttemptView(e.tier(), e.tryNumber(), e.outcome(), e.reason(), e.inputTokens(),
                    e.outputTokens(), money(e.cost()), e.latency().toMillis());
        }
    }

    static TaskResponse of(RoutingResult result, List<LedgerEntry> entries) {
        String cost = money(entries.stream().map(LedgerEntry::cost).reduce(BigDecimal.ZERO, BigDecimal::add));
        List<AttemptView> attempts = entries.stream().map(AttemptView::of).toList();
        String id = result.task().id();
        return switch (result) {
            case RoutingResult.Routed r ->
                    new TaskResponse(id, Status.ROUTED, r.tier(), r.completion().text(), null, cost, attempts);
            case RoutingResult.Failed f ->
                    new TaskResponse(id, Status.FAILED, null, null, f.reason(), cost, attempts);
        };
    }

    static String money(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }

    /** Omits the answer: Spring MVC logs response objects with toString() at DEBUG level. */
    @Override
    public String toString() {
        return "TaskResponse[taskId=%s, status=%s, tier=%s, failureReason=%s, cost=%s, attempts=%d]"
                .formatted(taskId, status, tier, failureReason, cost, attempts.size());
    }
}
