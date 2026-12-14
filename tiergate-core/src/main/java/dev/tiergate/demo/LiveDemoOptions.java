package dev.tiergate.demo;

import dev.tiergate.client.ClientConfig;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Command-line options for {@link LiveDemo}. Every option is {@code --name=value}
 * except the {@code --show-answers} and {@code --help} flags.
 *
 * @param endpoint      chat-completions URL for the Ollama (or other local) server
 * @param localModel    model for the LOCAL tier
 * @param mid           MID tier, if configured
 * @param large         LARGE tier, if configured
 * @param taskIds       bench task ids to run; empty means all 30
 * @param timeout       request timeout per call
 * @param showAnswers   print accepted answers (prompts are never printed)
 */
public record LiveDemoOptions(URI endpoint, String localModel, Optional<TierTarget> mid, Optional<TierTarget> large,
                              List<String> taskIds, Duration timeout, boolean showAnswers) {

    /** Tasks run when {@code --tasks} is not given: a mix of types and difficulties. */
    public static final List<String> DEFAULT_TASKS =
            List.of("inv-01", "inv-04", "con-02", "code-01", "code-07", "sent-02", "hr-01", "hr-03");

    /**
     * A MID or LARGE tier: a model on the local server, or on a separate endpoint.
     *
     * @param model    model name
     * @param endpoint separate endpoint (e.g. a hosted API); empty to use the local server
     * @param keyEnv   environment variable holding that endpoint's API key; empty for none
     */
    public record TierTarget(String model, Optional<URI> endpoint, Optional<String> keyEnv) {
    }

    /** Thrown for bad arguments; the message is shown with the usage text. */
    public static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        UsageException(String message) {
            super(message);
        }
    }

    private static final Set<String> KEYS = Set.of("endpoint", "local", "mid", "large", "mid-endpoint",
            "mid-key-env", "large-endpoint", "large-key-env", "tasks", "timeout-seconds");
    private static final Set<String> FLAGS = Set.of("show-answers", "help");

    public static final String USAGE = """
            Usage: LiveDemo [options]

              --local=MODEL             LOCAL tier model on the local server (default: llama3.2)
              --mid=MODEL               add a MID tier
              --large=MODEL             add a LARGE tier
              --endpoint=URL            local server (default: %s)
              --mid-endpoint=URL        put MID on another endpoint, e.g. a hosted API (https only)
              --mid-key-env=VAR         environment variable with MID's API key
              --large-endpoint=URL      put LARGE on another endpoint (https only)
              --large-key-env=VAR       environment variable with LARGE's API key
              --tasks=ID,ID,...|all     bench tasks to run (default: %s)
              --timeout-seconds=N       per-call timeout (default: 120)
              --show-answers            print accepted answers (prompts are never printed)
              --help                    show this text

            Example, all tiers on Ollama, no API key:
              ollama pull llama3.2:1b && ollama pull llama3.2:3b && ollama pull qwen2.5-coder:7b
              mvn -q -pl tiergate-core compile exec:java -Dexec.mainClass=dev.tiergate.demo.LiveDemo \\
                -Dexec.args="--local=llama3.2:1b --mid=llama3.2:3b --large=qwen2.5-coder:7b"
            """.formatted(ClientConfig.OLLAMA_ENDPOINT, String.join(",", DEFAULT_TASKS));

    /** Parses arguments. Returns empty if {@code --help} was given. */
    public static Optional<LiveDemoOptions> parse(String... args) throws UsageException {
        Map<String, String> values = new LinkedHashMap<>();
        boolean showAnswers = false;
        for (String arg : args) {
            if (!arg.startsWith("--")) {
                throw new UsageException("unexpected argument: " + arg);
            }
            String body = arg.substring(2);
            int eq = body.indexOf('=');
            if (eq < 0) {
                if (!FLAGS.contains(body)) {
                    throw new UsageException("unknown flag: --" + body);
                }
                if (body.equals("help")) {
                    return Optional.empty();
                }
                showAnswers = true;
                continue;
            }
            String key = body.substring(0, eq);
            String value = body.substring(eq + 1).strip();
            if (!KEYS.contains(key)) {
                throw new UsageException("unknown option: --" + key);
            }
            if (value.isEmpty()) {
                throw new UsageException("--" + key + " needs a value");
            }
            if (values.put(key, value) != null) {
                throw new UsageException("--" + key + " given twice");
            }
        }

        URI endpoint = uri(values.getOrDefault("endpoint", ClientConfig.OLLAMA_ENDPOINT.toString()), "endpoint");
        Optional<TierTarget> mid = target(values, "mid");
        Optional<TierTarget> large = target(values, "large");

        String tasks = values.getOrDefault("tasks", String.join(",", DEFAULT_TASKS));
        List<String> taskIds = tasks.equalsIgnoreCase("all")
                ? List.of()
                : List.of(tasks.split("\\s*,\\s*"));

        Duration timeout;
        try {
            timeout = Duration.ofSeconds(Long.parseLong(values.getOrDefault("timeout-seconds", "120")));
        } catch (NumberFormatException e) {
            throw new UsageException("--timeout-seconds must be a whole number");
        }
        if (timeout.isZero() || timeout.isNegative()) {
            throw new UsageException("--timeout-seconds must be positive");
        }

        return Optional.of(new LiveDemoOptions(endpoint, values.getOrDefault("local", "llama3.2"),
                mid, large, taskIds, timeout, showAnswers));
    }

    private static Optional<TierTarget> target(Map<String, String> values, String tier) throws UsageException {
        String model = values.get(tier);
        String rawEndpoint = values.get(tier + "-endpoint");
        Optional<String> keyEnv = Optional.ofNullable(values.get(tier + "-key-env"));
        if (model == null) {
            if (rawEndpoint != null || keyEnv.isPresent()) {
                throw new UsageException("--" + tier + "-endpoint and --" + tier + "-key-env need --" + tier + "=MODEL");
            }
            return Optional.empty();
        }
        if (keyEnv.isPresent() && rawEndpoint == null) {
            throw new UsageException("--" + tier + "-key-env needs --" + tier + "-endpoint");
        }
        Optional<URI> parsed = rawEndpoint == null
                ? Optional.empty()
                : Optional.of(uri(rawEndpoint, tier + "-endpoint"));
        return Optional.of(new TierTarget(model, parsed, keyEnv));
    }

    private static URI uri(String value, String option) throws UsageException {
        try {
            URI u = URI.create(value);
            if (u.getScheme() == null || u.getHost() == null) {
                throw new IllegalArgumentException();
            }
            return u;
        } catch (IllegalArgumentException e) {
            throw new UsageException("--" + option + " is not a valid URL");
        }
    }
}
