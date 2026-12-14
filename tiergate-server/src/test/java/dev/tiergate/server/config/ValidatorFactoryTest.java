package dev.tiergate.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.server.config.TiergateProperties.RegexMode;
import dev.tiergate.server.config.TiergateProperties.ValidatorProperties;
import dev.tiergate.server.config.TiergateProperties.ValidatorType;
import dev.tiergate.validate.FieldType;
import dev.tiergate.validate.ValidatorRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ValidatorFactoryTest {

    private static ValidatorProperties of(ValidatorType type) {
        return new ValidatorProperties(type, null, null, RegexMode.MATCHES, null);
    }

    private static ValidatorProperties json(Map<String, FieldType> fields) {
        return new ValidatorProperties(ValidatorType.JSON_SHAPE, fields, null, RegexMode.MATCHES, null);
    }

    private static ValidatorProperties regex(String pattern, RegexMode mode) {
        return new ValidatorProperties(ValidatorType.REGEX, null, pattern, mode, null);
    }

    private static ValidatorProperties allOf(String... ids) {
        return new ValidatorProperties(ValidatorType.ALL_OF, null, null, RegexMode.MATCHES, List.of(ids));
    }

    private static ConfigException failure(Map<String, ValidatorProperties> specs) {
        return assertThrows(ConfigException.class, () -> ValidatorFactory.build(specs));
    }

    @Test
    void buildsEveryType() {
        Map<String, ValidatorProperties> specs = new LinkedHashMap<>();
        specs.put("shape", json(Map.of("name", FieldType.STRING)));
        specs.put("label", regex("yes|no", RegexMode.MATCHES));
        specs.put("mentions-date", regex("\\d{4}-\\d{2}-\\d{2}", RegexMode.CONTAINS));
        specs.put("no-secrets", of(ValidatorType.SECRET_SCAN));
        specs.put("compiles", of(ValidatorType.JAVA_COMPILE));
        specs.put("safe-shape", allOf("shape", "no-secrets"));

        ValidatorRegistry r = ValidatorFactory.build(specs);

        assertTrue(r.get("shape").validate("{\"name\":\"Ada\"}").pass());
        assertFalse(r.get("shape").validate("{}").pass());
        assertTrue(r.get("label").validate(" yes ").pass());
        assertFalse(r.get("label").validate("yes please").pass());
        assertTrue(r.get("mentions-date").validate("due 2026-01-31 ok").pass());
        assertFalse(r.get("no-secrets").validate("-----BEGIN " + "PRIVATE KEY-----").pass());
        assertTrue(r.get("compiles").validate("class A { }").pass());
        assertEquals("SecretScanValidator: possible secret: private key block",
                r.get("safe-shape").validate("{\"name\":\"-----BEGIN " + "PRIVATE KEY-----\"}").reason());
    }

    @Test
    void allOfCanReferenceAnotherAllOf() {
        Map<String, ValidatorProperties> specs = new LinkedHashMap<>();
        specs.put("outer", allOf("inner"));
        specs.put("inner", allOf("no-secrets"));
        specs.put("no-secrets", of(ValidatorType.SECRET_SCAN));
        assertTrue(ValidatorFactory.build(specs).get("outer").validate("hello").pass());
    }

    @Test
    void reportsThePropertyThatIsWrong() {
        assertEquals("tiergate.validators: at least one validator is required",
                failure(Map.of()).getMessage());
        assertEquals("tiergate.validators.v.type",
                failure(Map.of("v", of(null))).property());
        assertEquals("tiergate.validators.v.fields",
                failure(Map.of("v", json(Map.of()))).property());
        assertEquals("tiergate.validators.v.pattern",
                failure(Map.of("v", regex(null, RegexMode.MATCHES))).property());
        assertEquals("tiergate.validators.v.of",
                failure(Map.of("v", allOf())).property());
    }

    @Test
    void invalidRegexIsAConfigError() {
        ConfigException e = failure(Map.of("v", regex("(unclosed", RegexMode.MATCHES)));
        assertEquals("tiergate.validators.v.pattern", e.property());
        assertTrue(e.getMessage().contains("invalid regular expression"), e.getMessage());
    }

    @Test
    void unknownReferenceIsNamed() {
        ConfigException e = failure(Map.of("v", allOf("nope")));
        assertEquals("tiergate.validators.v.of: unknown validator id 'nope'", e.getMessage());
    }

    @Test
    void cyclesAreDetected() {
        Map<String, ValidatorProperties> specs = new LinkedHashMap<>();
        specs.put("a", allOf("b"));
        specs.put("b", allOf("a"));
        ConfigException e = failure(specs);
        assertTrue(e.getMessage().contains("cycle: a -> b -> a"), e.getMessage());

        ConfigException self = failure(Map.of("s", allOf("s")));
        assertTrue(self.getMessage().contains("cycle: s -> s"), self.getMessage());
    }
}
