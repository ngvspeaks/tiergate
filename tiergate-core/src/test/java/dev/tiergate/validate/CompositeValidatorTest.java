package dev.tiergate.validate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CompositeValidatorTest {

    private final CompositeValidator jsonWithoutSecrets = CompositeValidator.allOf(
            JsonShapeValidator.builder().require("name", FieldType.STRING).build(),
            new SecretScanValidator());

    @Test
    void passesWhenAllPass() {
        assertTrue(jsonWithoutSecrets.validate("{\"name\":\"Ada\"}").pass());
    }

    @Test
    void failsWithNameOfFailingChild() {
        Verdict shape = jsonWithoutSecrets.validate("{}");
        assertEquals("JsonShapeValidator: missing field 'name'", shape.reason());

        Verdict secret = jsonWithoutSecrets.validate("{\"name\":\"-----BEGIN " + "PRIVATE KEY-----\"}");
        assertFalse(secret.pass());
        assertEquals("SecretScanValidator: possible secret: private key block", secret.reason());
    }

    @Test
    void stopsAtFirstFailure() {
        var calls = new AtomicInteger();
        Validator counting = out -> {
            calls.incrementAndGet();
            return Verdict.ok();
        };
        CompositeValidator c = CompositeValidator.allOf(out -> Verdict.fail("no"), counting);
        assertFalse(c.validate("x").pass());
        assertEquals(0, calls.get());
    }

    @Test
    void requiresAtLeastOneChild() {
        assertThrows(IllegalArgumentException.class, CompositeValidator::allOf);
    }

    @Test
    void registryLooksUpById() {
        var registry = ValidatorRegistry.builder()
                .register("no-secrets", new SecretScanValidator())
                .build();
        assertTrue(registry.contains("no-secrets"));
        assertEquals(java.util.List.of("no-secrets"), java.util.List.copyOf(registry.ids()));
        assertTrue(registry.get("no-secrets").validate("hello").pass());
        assertThrows(IllegalArgumentException.class, () -> registry.get("missing"));
        assertThrows(IllegalArgumentException.class, () -> ValidatorRegistry.builder()
                .register("a", new SecretScanValidator())
                .register("a", new SecretScanValidator()));
    }
}
