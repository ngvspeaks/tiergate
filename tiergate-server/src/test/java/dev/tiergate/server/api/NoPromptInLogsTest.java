package dev.tiergate.server.api;

import static dev.tiergate.server.api.ApiClient.task;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.bench.BenchCase;
import dev.tiergate.bench.BenchTasks;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

/**
 * With Spring MVC logging at TRACE, which prints request and response objects in full
 * (DEBUG cuts them to 100 characters, which would hide a leak from this test), no prompt
 * and no answer may appear in the log, whether the request succeeds, fails validation,
 * or is malformed.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "logging.level.org.springframework.web=TRACE",
        "logging.level.org.springframework.http=TRACE",
        "logging.level.dev.tiergate=DEBUG"})
@ActiveProfiles("fake")
@ExtendWith(OutputCaptureExtension.class)
class NoPromptInLogsTest {

    @LocalServerPort
    private int port;

    @Test
    void promptsAndAnswersNeverReachTheLog(CapturedOutput output) {
        ApiClient api = new ApiClient(port);
        BenchCase routed = BenchTasks.publicCases().stream()
                .filter(c -> c.difficulty() == BenchTasks.MID_SKILL).findFirst().orElseThrow();
        BenchCase sensitive = BenchTasks.sensitiveCases().getFirst();
        String marker = "PROMPT-MARKER-" + UUID.randomUUID();

        for (BenchCase c : new BenchCase[] {routed, sensitive}) {
            assertTrue(api.postJson("/v1/tasks", task(c.task().id(), c.task().prompt(),
                    c.task().sensitivity().name(), c.task().validatorId())).status() < 500);
        }
        assertEquals(400, api.postJson("/v1/tasks", task(null, marker, null, "sentiment")).status());
        assertEquals(400, api.postJson("/v1/tasks", task(null, marker, "NOPE", "sentiment")).status());
        assertEquals(400, api.post("/v1/tasks", "{\"prompt\":\"" + marker).status());

        String log = output.getAll();
        assertTrue(log.contains("TaskRequest[id=" + routed.task().id()),
                "MVC request logging must be on, or this test proves nothing");
        for (BenchCase c : new BenchCase[] {routed, sensitive}) {
            assertFalse(log.contains(c.task().prompt()), c.task().id() + " prompt in log");
            assertFalse(log.contains(c.goodAnswer()), c.task().id() + " answer in log");
        }
        assertFalse(log.contains(marker), "rejected prompt in log");
    }
}
