package dev.tiergate.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelCallException;
import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Task;
import dev.tiergate.model.TaskType;
import java.util.List;
import org.junit.jupiter.api.Test;

class FakeModelClientTest {

    private static final BenchCase MEDIUM = new BenchCase(
            new Task("m", TaskType.FREE_TEXT, "classify this", Sensitivity.PUBLIC, "sentiment"),
            2, "positive", FailureMode.PROSE);

    @Test
    void answersCorrectlyOnlyWhenSkillReachesDifficulty() {
        assertEquals(MEDIUM.badAnswer(), new FakeModelClient("l", 1, List.of(MEDIUM)).complete("classify this").text());
        assertEquals("positive", new FakeModelClient("m", 2, List.of(MEDIUM)).complete("classify this").text());
        assertEquals("positive", new FakeModelClient("x", 3, List.of(MEDIUM)).complete("classify this").text());
    }

    @Test
    void isDeterministic() {
        var fake = new FakeModelClient("l", 1, List.of(MEDIUM));
        Completion a = fake.complete("classify this");
        Completion b = fake.complete("classify this");
        assertEquals(a, b);
        assertEquals(2, fake.calls());
    }

    @Test
    void tokensAreAboutFourCharactersEachRoundedUp() {
        assertEquals(1, FakeModelClient.estimateTokens(""));
        assertEquals(1, FakeModelClient.estimateTokens("abcd"));
        assertEquals(2, FakeModelClient.estimateTokens("abcde"));
        Completion c = new FakeModelClient("m", 2, List.of(MEDIUM)).complete("classify this");
        assertEquals(4, c.inputTokens());   // 13 chars
        assertEquals(2, c.outputTokens());  // 8 chars
    }

    @Test
    void unknownPromptIsACallError() {
        var fake = new FakeModelClient("l", 1, List.of(MEDIUM));
        assertThrows(ModelCallException.class, () -> fake.complete("something else"));
    }

    @Test
    void rejectsDuplicatePrompts() {
        assertThrows(IllegalArgumentException.class, () -> new FakeModelClient("l", 1, List.of(MEDIUM, MEDIUM)));
    }

    @Test
    void failureModesChangeTheAnswer() {
        String json = "{\"a\":\"x\",\"n\":1,\"ok\":true}";
        assertEquals("{\"a\":\"x\",\"n\":1,\"ok\":true", FailureMode.MALFORMED_JSON.apply(json));
        assertEquals("{\"n\":1,\"ok\":true}", FailureMode.MISSING_FIELD.apply(json));
        assertEquals("{\"a\":\"x\",\"n\":\"1\",\"ok\":true}", FailureMode.WRONG_TYPE.apply(json));
        assertNotEquals(json, FailureMode.PROSE.apply(json));
        assertThrows(IllegalStateException.class, () -> FailureMode.WRONG_TYPE.apply("{\"a\":\"x\"}"));
    }
}
