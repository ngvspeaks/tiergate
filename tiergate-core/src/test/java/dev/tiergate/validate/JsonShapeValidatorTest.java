package dev.tiergate.validate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonShapeValidatorTest {

    private final JsonShapeValidator invoice = JsonShapeValidator.builder()
            .require("vendor", FieldType.STRING)
            .require("total", FieldType.NUMBER)
            .require("lines", FieldType.INTEGER)
            .require("paid", FieldType.BOOLEAN)
            .require("items", FieldType.ARRAY)
            .require("meta", FieldType.OBJECT)
            .build();

    private static final String GOOD = """
            {"vendor":"Acme","total":12.5,"lines":2,"paid":false,"items":[],"meta":{},"extra":"ok"}""";

    @Test
    void acceptsMatchingObject() {
        assertTrue(invoice.validate(GOOD).pass());
    }

    @Test
    void acceptsObjectInsideASingleCodeFence() {
        assertTrue(invoice.validate("```json\n" + GOOD + "\n```").pass());
    }

    @Test
    void rejectsProseAroundTheFence() {
        assertFalse(invoice.validate("Here you go:\n```json\n" + GOOD + "\n```").pass());
    }

    @Test
    void reportsMissingField() {
        Verdict v = invoice.validate("""
                {"total":1,"lines":1,"paid":true,"items":[],"meta":{}}""");
        assertFalse(v.pass());
        assertEquals("missing field 'vendor'", v.reason());
    }

    @Test
    void nullCountsAsMissing() {
        Verdict v = invoice.validate(GOOD.replace("\"Acme\"", "null"));
        assertEquals("missing field 'vendor'", v.reason());
    }

    @Test
    void reportsWrongType() {
        Verdict v = invoice.validate(GOOD.replace("12.5", "\"12.5\""));
        assertFalse(v.pass());
        assertEquals("field 'total' should be NUMBER but was STRING", v.reason());
    }

    @Test
    void integerRejectsDecimal() {
        assertFalse(invoice.validate(GOOD.replace("\"lines\":2", "\"lines\":2.5")).pass());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not json",
            "{\"vendor\": ",
            "{} {}",                                  // trailing content
            "{\"a\":1,\"a\":2}",                      // duplicate key
            "[1,2,3]",                                // not an object
            ""
    })
    void rejectsMalformedOrNonObject(String output) {
        assertFalse(invoice.validate(output).pass(), output);
    }

    @Test
    void parseErrorDoesNotEchoTheOutput() {
        String output = "{\"ssn\": 123-45-6789}";
        Verdict v = invoice.validate(output);
        assertFalse(v.pass());
        assertFalse(v.reason().contains("6789"), v.reason());
    }
}
