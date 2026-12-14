package dev.tiergate.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.client.ClientConfig;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LiveDemoOptionsTest {

    private static LiveDemoOptions parse(String... args) throws Exception {
        return LiveDemoOptions.parse(args).orElseThrow();
    }

    @Test
    void defaults() throws Exception {
        LiveDemoOptions o = parse();
        assertEquals(ClientConfig.OLLAMA_ENDPOINT, o.endpoint());
        assertEquals("llama3.2", o.localModel());
        assertTrue(o.mid().isEmpty() && o.large().isEmpty());
        assertEquals(LiveDemoOptions.DEFAULT_TASKS, o.taskIds());
        assertEquals(Duration.ofSeconds(120), o.timeout());
        assertFalse(o.showAnswers());
    }

    @Test
    void parsesTiersTasksAndFlags() throws Exception {
        LiveDemoOptions o = parse("--local=a", "--mid=b", "--large=c",
                "--large-endpoint=https://api.example.com/v1/chat/completions", "--large-key-env=K",
                "--tasks=inv-01, code-01", "--timeout-seconds=30", "--show-answers");
        assertEquals("a", o.localModel());
        assertEquals(new LiveDemoOptions.TierTarget("b", Optional.empty(), Optional.empty()), o.mid().orElseThrow());
        assertEquals(new LiveDemoOptions.TierTarget("c",
                Optional.of(URI.create("https://api.example.com/v1/chat/completions")), Optional.of("K")),
                o.large().orElseThrow());
        assertEquals(List.of("inv-01", "code-01"), o.taskIds());
        assertEquals(Duration.ofSeconds(30), o.timeout());
        assertTrue(o.showAnswers());
    }

    @Test
    void allTasksIsAnEmptyList() throws Exception {
        assertEquals(List.of(), parse("--tasks=all").taskIds());
    }

    @Test
    void helpReturnsEmpty() throws Exception {
        assertTrue(LiveDemoOptions.parse("--help").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "positional",
            "--unknown=1",
            "--verbose",
            "--local=",
            "--timeout-seconds=abc",
            "--timeout-seconds=0",
            "--endpoint=not a url",
            "--mid-endpoint=https://api.example.com/x",   // endpoint without --mid
            "--mid-key-env=K"                             // key without --mid
    })
    void rejectsBadArguments(String arg) {
        assertThrows(LiveDemoOptions.UsageException.class, () -> LiveDemoOptions.parse(arg));
    }

    @Test
    void rejectsKeyWithoutEndpointAndDuplicates() {
        assertThrows(LiveDemoOptions.UsageException.class, () -> LiveDemoOptions.parse("--mid=m", "--mid-key-env=K"));
        assertThrows(LiveDemoOptions.UsageException.class, () -> LiveDemoOptions.parse("--local=a", "--local=b"));
    }
}
