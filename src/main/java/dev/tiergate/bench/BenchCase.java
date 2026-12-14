package dev.tiergate.bench;

import dev.tiergate.model.Task;
import java.util.Objects;

/**
 * A bench task plus what the fake models need to answer it.
 *
 * @param task        the task to route
 * @param difficulty  1 to 4; a fake answers correctly only if its skill is at least this
 * @param goodAnswer  the correct answer, which passes the task's validator
 * @param failureMode how the answer goes wrong when the model is not skilled enough
 */
public record BenchCase(Task task, int difficulty, String goodAnswer, FailureMode failureMode) {

    public BenchCase {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(goodAnswer, "goodAnswer");
        Objects.requireNonNull(failureMode, "failureMode");
        if (difficulty < 1 || difficulty > 4) {
            throw new IllegalArgumentException("difficulty must be 1..4");
        }
    }

    public String badAnswer() {
        return failureMode.apply(goodAnswer);
    }
}
