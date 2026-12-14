package dev.tiergate.validate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Fixtures are assembled from pieces so this file does not itself look like it leaks
 * credentials to repository secret scanners. None of them are real.
 */
class SecretScanValidatorTest {

    private final SecretScanValidator scanner = new SecretScanValidator();

    private static String repeat(char c, int n) {
        return String.valueOf(c).repeat(n);
    }

    static Stream<Arguments> leaks() {
        return Stream.of(
                Arguments.of("private key block",
                        "-----BEGIN " + "RSA PRIVATE KEY-----\nMIIE...\n-----END RSA PRIVATE KEY-----"),
                Arguments.of("private key block", "-----BEGIN " + "PRIVATE KEY-----"),
                Arguments.of("AWS access key id", "key = AK" + "IA" + repeat('Q', 16)),
                Arguments.of("GitHub token", "gh" + "p_" + repeat('a', 36)),
                Arguments.of("Slack token", "xo" + "xb-" + "1234567890-abcdef"),
                Arguments.of("Google API key", "AI" + "za" + repeat('x', 35)),
                Arguments.of("Stripe secret key", "sk" + "_live_" + repeat('9', 24)),
                Arguments.of("sk- style API key", "OPENAI_API_KEY=sk" + "-" + repeat('Z', 40)),
                Arguments.of("JWT", "ey" + "JhbGciOiJIUzI1NiJ9." + "ey" + "JzdWIiOiIxMjM0In0." + repeat('s', 20)),
                Arguments.of("bearer token", "Authorization: Bearer " + repeat('t', 30)),
                Arguments.of("hard-coded secret", "String dbPassword = \"" + "hunter2hunter2!" + "\";"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("leaks")
    void rejectsLeakAndNamesRuleWithoutEchoingIt(String rule, String output) {
        Verdict v = scanner.validate(output);
        assertFalse(v.pass(), output);
        assertTrue(v.reason().endsWith(rule), v.reason());
        assertFalse(v.reason().contains(output.strip()), "reason must not echo the secret");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "public int add(int a, int b) { return a + b; }",
            "{\"vendor\":\"Acme\",\"total\":12.5}",
            "Set the API key via the TIERGATE_API_KEY environment variable.",
            "String apiKey = System.getenv(\"API_KEY\");",
            "task-1234567890 and sk-short"
    })
    void acceptsOrdinaryOutput(String output) {
        assertTrue(scanner.validate(output).pass(), output);
    }

    @Test
    void findsSecretsEmbeddedInStructuredOutput() {
        String key = "AK" + "IA" + repeat('Q', 16);
        assertFalse(scanner.validate("{\"config\":{\"aws\":\"" + key + "\"}}").pass());
        assertFalse(scanner.validate("```yaml\ncreds:\n  id: " + key + "\n```").pass());
        assertFalse(scanner.validate("line one\nline two\nauthorization: BEARER " + repeat('t', 30)).pass());
    }

    @Test
    void emptyOutputPasses() {
        assertTrue(scanner.validate("").pass());
    }
}
