package dev.tiergate.server.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.tiergate.bench.BenchCase;
import dev.tiergate.bench.BenchTasks;
import dev.tiergate.model.Task;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.SerializationFeature;

/**
 * The request bodies in {@code tiergate-server/examples/}, which the README's curl examples
 * send, are bench tasks. This test keeps them identical to {@link BenchTasks}, so the fake
 * profile always recognises them. Regenerate with
 * {@code mvn -pl tiergate-server -am test -Dtest=ExamplesTest -Dsurefire.failIfNoSpecifiedTests=false
 * -Dtiergate.writeExamples=true}.
 */
class ExamplesTest {

    /** One example per outcome: answered on LOCAL, escalated to LARGE, SENSITIVE failed on LOCAL. */
    static final List<String> IDS = List.of("sent-01", "inv-04", "hr-03");

    private static final Path DIR = Path.of("examples");

    @Test
    void examplesAreExactlyTheBenchTasks() throws IOException {
        boolean write = Boolean.getBoolean("tiergate.writeExamples");
        if (write) {
            Files.createDirectories(DIR);
        }
        for (String id : IDS) {
            Path file = DIR.resolve(id + ".json");
            String expected = render(BenchTasks.all().stream()
                    .map(BenchCase::task).filter(t -> t.id().equals(id)).findFirst().orElseThrow());
            if (write) {
                Files.writeString(file, expected);
            }
            assertEquals(expected, Files.readString(file), file + " is out of date; see this class's Javadoc");
        }
        try (Stream<Path> files = Files.list(DIR)) {
            assertEquals(IDS.stream().map(id -> id + ".json").sorted().toList(),
                    files.map(p -> p.getFileName().toString()).sorted().toList(), "unexpected files in " + DIR);
        }
    }

    private static String render(Task t) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", t.id());
        body.put("type", t.type().name());
        body.put("sensitivity", t.sensitivity().name());
        body.put("validatorId", t.validatorId());
        body.put("prompt", t.prompt());
        return ApiClient.JSON.writer().with(SerializationFeature.INDENT_OUTPUT).writeValueAsString(body) + "\n";
    }
}
