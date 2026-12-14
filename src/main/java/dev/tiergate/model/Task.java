package dev.tiergate.model;

import java.util.Objects;

/**
 * A unit of work to route.
 *
 * @param id          caller-chosen identifier, used in logs and the ledger
 * @param type        category of work
 * @param prompt      the prompt text; never logged
 * @param sensitivity whether the prompt may leave the machine
 * @param validatorId key of the validator that checks the answer
 */
public record Task(String id, TaskType type, String prompt, Sensitivity sensitivity, String validatorId) {

    public Task {
        requireNonBlank(id, "id");
        Objects.requireNonNull(type, "type");
        requireNonBlank(prompt, "prompt");
        Objects.requireNonNull(sensitivity, "sensitivity");
        requireNonBlank(validatorId, "validatorId");
    }

    public boolean isSensitive() {
        return sensitivity == Sensitivity.SENSITIVE;
    }

    /** Omits the prompt so a task can be logged safely. */
    @Override
    public String toString() {
        return "Task[id=%s, type=%s, sensitivity=%s, validatorId=%s]"
                .formatted(id, type, sensitivity, validatorId);
    }

    private static void requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
