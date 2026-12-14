package dev.tiergate.validate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RegexValidatorTest {

    @Test
    void fullMatchIgnoresSurroundingWhitespace() {
        var label = RegexValidator.matches("(?i)positive|negative|neutral");
        assertTrue(label.validate("  Positive\n").pass());
        assertFalse(label.validate("I think it is positive").pass());
    }

    @Test
    void containsFindsAnywhere() {
        var date = RegexValidator.contains("\\d{4}-\\d{2}-\\d{2}");
        assertTrue(date.validate("Due on 2026-03-01, please.").pass());
        Verdict v = date.validate("Due next week");
        assertFalse(v.pass());
        assertEquals("output does not contain /\\d{4}-\\d{2}-\\d{2}/", v.reason());
    }
}
