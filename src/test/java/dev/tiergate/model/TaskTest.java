package dev.tiergate.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TaskTest {

    private static Task task(String id, String prompt, Sensitivity s) {
        return new Task(id, TaskType.FREE_TEXT, prompt, s, "any");
    }

    @Test
    void sensitiveFlag() {
        assertTrue(task("t1", "p", Sensitivity.SENSITIVE).isSensitive());
        assertFalse(task("t1", "p", Sensitivity.PUBLIC).isSensitive());
    }

    @Test
    void rejectsBlankOrNullFields() {
        assertThrows(IllegalArgumentException.class, () -> task(" ", "p", Sensitivity.PUBLIC));
        assertThrows(IllegalArgumentException.class, () -> task("t1", "", Sensitivity.PUBLIC));
        assertThrows(NullPointerException.class, () -> task("t1", "p", null));
        assertThrows(NullPointerException.class,
                () -> new Task("t1", null, "p", Sensitivity.PUBLIC, "any"));
        assertThrows(IllegalArgumentException.class,
                () -> new Task("t1", TaskType.FREE_TEXT, "p", Sensitivity.PUBLIC, ""));
    }

    @Test
    void toStringNeverContainsThePrompt() {
        String secretPrompt = "patient record 12345";
        String s = task("t1", secretPrompt, Sensitivity.SENSITIVE).toString();
        assertFalse(s.contains(secretPrompt), s);
        assertTrue(s.contains("t1"));
    }

    @Test
    void completionRejectsNegativeTokens() {
        assertThrows(IllegalArgumentException.class, () -> new Completion("x", -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new Completion("x", 0, -1));
        assertThrows(NullPointerException.class, () -> new Completion(null, 0, 0));
    }
}
