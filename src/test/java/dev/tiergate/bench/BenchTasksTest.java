package dev.tiergate.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.model.TaskType;
import dev.tiergate.validate.ValidatorRegistry;
import dev.tiergate.validate.Verdict;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** The fixtures must be right, or the bench measures nothing. */
class BenchTasksTest {

    private static final ValidatorRegistry VALIDATORS = BenchTasks.validators();

    static Stream<BenchCase> cases() {
        return BenchTasks.all().stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void goodAnswerPassesAndBadAnswerFails(BenchCase c) {
        var validator = VALIDATORS.get(c.task().validatorId());
        Verdict good = validator.validate(c.goodAnswer());
        assertTrue(good.pass(), c.task().id() + " good answer rejected: " + good.reason());
        Verdict bad = validator.validate(c.badAnswer());
        assertFalse(bad.pass(), c.task().id() + " bad answer (" + c.failureMode() + ") accepted");
    }

    @Test
    void workloadShape() {
        List<BenchCase> all = BenchTasks.all();
        assertEquals(30, all.size());
        assertEquals(24, BenchTasks.publicCases().size());
        assertEquals(6, BenchTasks.sensitiveCases().size());
        for (TaskType type : TaskType.values()) {
            assertTrue(all.stream().anyMatch(c -> c.task().type() == type), "no task of type " + type);
        }
    }

    @Test
    void idsAndPromptsAreUnique() {
        var ids = new HashSet<String>();
        var prompts = new HashSet<String>();
        for (BenchCase c : BenchTasks.all()) {
            assertTrue(ids.add(c.task().id()), "duplicate id " + c.task().id());
            assertTrue(prompts.add(c.task().prompt()), "duplicate prompt " + c.task().id());
        }
    }

    @Test
    void everyFailureModeIsExercised() {
        var used = new HashSet<FailureMode>();
        BenchTasks.all().forEach(c -> used.add(c.failureMode()));
        assertEquals(new HashSet<>(List.of(FailureMode.values())), used);
    }
}
