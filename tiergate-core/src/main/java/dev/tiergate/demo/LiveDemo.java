package dev.tiergate.demo;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import dev.tiergate.bench.BenchCase;
import dev.tiergate.bench.BenchTasks;
import dev.tiergate.client.ClientConfig;
import dev.tiergate.client.OpenAiCompatibleClient;
import dev.tiergate.demo.LiveDemoOptions.TierTarget;
import dev.tiergate.ledger.Ledger;
import dev.tiergate.ledger.LedgerSummary;
import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Tier;
import dev.tiergate.router.Attempt;
import dev.tiergate.router.Router;
import dev.tiergate.router.RouterConfig;
import dev.tiergate.router.RoutingResult;
import dev.tiergate.router.TierSettings;
import java.io.IOException;
import java.io.PrintStream;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Runs bench tasks against real models: LOCAL on Ollama (or another OpenAI-compatible server
 * on localhost), and optionally MID and LARGE on bigger local models or a hosted API.
 *
 * <p>Prompts are never printed. Answers are printed only with {@code --show-answers}.
 * Costs use the bench's illustrative prices, so they show the mechanism, not a real bill.
 *
 * <pre>
 *   mvn -q -pl tiergate-core compile exec:java -Dexec.mainClass=dev.tiergate.demo.LiveDemo -Dexec.args="--help"
 * </pre>
 */
public final class LiveDemo {

    static final int OK = 0;
    static final int POLICY_BREACH = 1;
    static final int USAGE = 2;
    static final int SERVER_UNREACHABLE = 3;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private LiveDemo() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        LiveDemoOptions options;
        try {
            Optional<LiveDemoOptions> parsed = LiveDemoOptions.parse(args);
            if (parsed.isEmpty()) {
                out.print(LiveDemoOptions.USAGE);
                return OK;
            }
            options = parsed.get();
        } catch (LiveDemoOptions.UsageException e) {
            err.println("error: " + e.getMessage());
            err.println();
            err.print(LiveDemoOptions.USAGE);
            return USAGE;
        }

        List<BenchCase> cases;
        RouterConfig config;
        try {
            cases = selectCases(options.taskIds());
            config = routerConfig(options);
        } catch (IllegalArgumentException | IllegalStateException e) {
            err.println("error: " + e.getMessage());
            return USAGE;
        }

        if (!preflight(options, out, err)) {
            return SERVER_UNREACHABLE;
        }
        printSetup(options, config, cases, out);

        Ledger ledger = new Ledger(BenchTasks.PRICES);
        int hostedCallsForSensitive = 0;
        int allErrored = 0;
        try (Router router = new Router(config, BenchTasks.validators())) {
            for (BenchCase c : cases) {
                RoutingResult result = router.route(c.task());
                ledger.record(result);
                printResult(result, options.showAnswers(), out);
                if (c.task().isSensitive()) {
                    hostedCallsForSensitive += (int) result.attempts().stream()
                            .filter(a -> a.tier().isHosted()).count();
                }
                if (!result.attempts().isEmpty()
                        && result.attempts().stream().allMatch(a -> a instanceof Attempt.Errored)) {
                    allErrored++;
                }
            }
        }

        printSummary(ledger.summary(), hostedCallsForSensitive, out);
        if (allErrored == cases.size()) {
            err.println();
            err.println("Every call failed. Is the server running, and are the models pulled? See --help.");
        }
        if (hostedCallsForSensitive > 0) {
            err.println("POLICY BREACH: a SENSITIVE task reached a hosted tier");
            return POLICY_BREACH;
        }
        return OK;
    }

    // ------------------------------------------------------------ setup

    static List<BenchCase> selectCases(List<String> ids) {
        List<BenchCase> all = BenchTasks.all();
        if (ids.isEmpty()) {
            return all;
        }
        Map<String, BenchCase> byId = new LinkedHashMap<>();
        all.forEach(c -> byId.put(c.task().id(), c));
        List<BenchCase> selected = new ArrayList<>();
        for (String id : ids) {
            BenchCase c = byId.get(id);
            if (c == null) {
                throw new IllegalArgumentException("unknown task id '" + id + "'. Known ids: "
                        + String.join(",", byId.keySet()));
            }
            selected.add(c);
        }
        return selected;
    }

    static RouterConfig routerConfig(LiveDemoOptions o) {
        // The router's timeout is a backstop; the HTTP client's own timeout should fire first.
        TierSettings settings = TierSettings.of(0, o.timeout().plusSeconds(15));
        RouterConfig.Builder b = RouterConfig.builder().maxAttempts(3);
        b.tier(Tier.LOCAL, client(o.endpoint(), o.localModel(), Optional.empty(), o.timeout()), settings);
        o.mid().ifPresent(t -> b.tier(Tier.MID, client(t, o), settings));
        o.large().ifPresent(t -> b.tier(Tier.LARGE, client(t, o), settings));
        return b.build();
    }

    private static ModelClient client(TierTarget t, LiveDemoOptions o) {
        return client(t.endpoint().orElse(o.endpoint()), t.model(), t.keyEnv(), o.timeout());
    }

    private static ModelClient client(URI endpoint, String model, Optional<String> keyEnv, Duration timeout) {
        return new OpenAiCompatibleClient(new ClientConfig(endpoint, model, keyEnv,
                Duration.ofSeconds(5), timeout, Optional.empty()));
    }

    /**
     * If the local server is Ollama, checks it is up and has the models. Other local servers
     * (no {@code /api/tags}) are not checked. Returns false only if the server is unreachable.
     */
    static boolean preflight(LiveDemoOptions o, PrintStream out, PrintStream err) {
        URI tags = o.endpoint().resolve("/api/tags");
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        HttpResponse<String> response;
        try {
            response = http.send(HttpRequest.newBuilder(tags).timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            err.println("Cannot reach the local model server at " + o.endpoint().getHost() + ":"
                    + o.endpoint().getPort() + " (" + e.getClass().getSimpleName() + ").");
            err.println("Start Ollama with `ollama serve`, or pass --endpoint=URL for another server.");
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (response.statusCode() != 200) {
            return true; // not Ollama, or no tags endpoint: skip the model check
        }
        Set<String> installed = new TreeSet<>();
        try {
            for (JsonNode m : MAPPER.readTree(response.body()).path("models")) {
                installed.add(m.path("name").asString());
            }
        } catch (JacksonException e) {
            return true;
        }
        for (String model : localModels(o)) {
            if (!installed.contains(model) && !installed.contains(model + ":latest")) {
                out.println("warning: model '" + model + "' is not pulled. Run: ollama pull " + model);
            }
        }
        return true;
    }

    /** Models that will be served by the local endpoint. */
    private static List<String> localModels(LiveDemoOptions o) {
        List<String> models = new ArrayList<>();
        models.add(o.localModel());
        for (Optional<TierTarget> t : List.of(o.mid(), o.large())) {
            t.filter(x -> x.endpoint().isEmpty()).ifPresent(x -> models.add(x.model()));
        }
        return models;
    }

    // ------------------------------------------------------------ output

    private static void printSetup(LiveDemoOptions o, RouterConfig config, List<BenchCase> cases, PrintStream out) {
        out.println("tiergate live demo");
        out.println("  LOCAL  " + o.localModel() + " @ " + o.endpoint().getHost());
        o.mid().ifPresent(t -> out.println("  MID    " + describe(t, o)));
        o.large().ifPresent(t -> out.println("  LARGE  " + describe(t, o)));
        if (config.configuredTiers().size() == 1) {
            out.println("  (LOCAL only: add --mid=MODEL and --large=MODEL to see escalation)");
        }
        long sensitive = cases.stream().filter(c -> c.task().isSensitive()).count();
        out.printf("  %d tasks (%d SENSITIVE, which stay on LOCAL). Prompts are not printed.%n",
                cases.size(), sensitive);
        out.println();
    }

    private static String describe(TierTarget t, LiveDemoOptions o) {
        URI e = t.endpoint().orElse(o.endpoint());
        return t.model() + " @ " + e.getHost() + t.keyEnv().map(k -> " (key from $" + k + ")").orElse("");
    }

    private static void printResult(RoutingResult r, boolean showAnswer, PrintStream out) {
        String end = switch (r) {
            case RoutingResult.Routed routed -> "-> " + routed.tier();
            case RoutingResult.Failed failed -> "-> FAILED " + failed.reason();
        };
        out.printf("%-9s %-9s %s%n", r.task().id(), r.task().sensitivity(), end);
        for (Attempt a : r.attempts()) {
            out.printf("    %s#%d %6d ms  %s%n", a.tier(), a.tryNumber(), a.latency().toMillis(), a.reason());
        }
        if (showAnswer && r instanceof RoutingResult.Routed routed) {
            routed.completion().text().lines().forEach(line -> out.println("    | " + line));
        }
    }

    private static void printSummary(LedgerSummary s, int hostedCallsForSensitive, PrintStream out) {
        out.println();
        out.printf("passed %d/%d tasks, %d calls (%s)%n", s.tasksPassed(), s.tasks(), s.calls(),
                s.callsByTier().entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(e -> e.getKey() + " " + e.getValue())
                        .collect(Collectors.joining(", ")));
        out.printf("cost at the bench's illustrative prices: $%s (LARGE-only estimate for PUBLIC tasks: $%s, "
                        + "savings %s%%)%n",
                s.totalCost().setScale(6, RoundingMode.HALF_UP).toPlainString(),
                s.largeOnlyEstimate().setScale(6, RoundingMode.HALF_UP).toPlainString(),
                s.savingsPercent().toPlainString());
        out.println("calls to hosted tiers for SENSITIVE tasks: " + hostedCallsForSensitive);
    }
}
