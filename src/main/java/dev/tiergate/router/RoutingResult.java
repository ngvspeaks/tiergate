package dev.tiergate.router;

import dev.tiergate.model.Completion;
import dev.tiergate.model.Task;
import dev.tiergate.model.Tier;
import java.util.List;
import java.util.stream.Collectors;

/** What happened to one task: every attempt, and either the accepted answer or why there is none. */
public sealed interface RoutingResult {

    Task task();

    List<Attempt> attempts();

    /** The accepted completion, or throws {@link RoutingException} if routing failed. */
    Completion orThrow();

    /** A validated answer was produced on {@code tier}. */
    record Routed(Task task, Tier tier, Completion completion, List<Attempt> attempts) implements RoutingResult {
        public Routed {
            attempts = List.copyOf(attempts);
        }

        @Override
        public Completion orThrow() {
            return completion;
        }
    }

    /** No validated answer. */
    record Failed(Task task, Reason reason, List<Attempt> attempts) implements RoutingResult {
        public Failed {
            attempts = List.copyOf(attempts);
        }

        @Override
        public Completion orThrow() {
            throw new RoutingException(this);
        }

        /** One line per attempt, safe to log. */
        public String describe() {
            String trail = attempts.stream()
                    .map(a -> "%s#%d %s".formatted(a.tier(), a.tryNumber(), a.reason()))
                    .collect(Collectors.joining("; "));
            return "task %s failed (%s): %s".formatted(task.id(), reason, trail.isEmpty() ? "no attempts" : trail);
        }
    }

    enum Reason {
        /** A SENSITIVE task failed on LOCAL. It is not escalated to a hosted tier. */
        SENSITIVE_LOCAL_FAILED,
        /** Every allowed tier was tried and none produced a valid answer. */
        ALL_TIERS_FAILED,
        /** The per-task call cap was reached first. */
        MAX_ATTEMPTS_REACHED,
        /** No configured tier is allowed for this task, so nothing was called. */
        NO_ALLOWED_TIER
    }

    /** Thrown by {@link Failed#orThrow()}. */
    final class RoutingException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient Failed result;

        RoutingException(Failed result) {
            super(result.describe());
            this.result = result;
        }

        public Failed result() {
            return result;
        }
    }
}
