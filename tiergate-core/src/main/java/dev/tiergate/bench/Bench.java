package dev.tiergate.bench;

import dev.tiergate.ledger.Ledger;
import dev.tiergate.ledger.LedgerSummary;
import dev.tiergate.model.Tier;
import dev.tiergate.router.Attempt;
import dev.tiergate.router.Router;
import dev.tiergate.router.RouterConfig;
import dev.tiergate.router.RoutingResult;
import dev.tiergate.validate.ValidatorRegistry;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Runs the bench workload through three routing modes using deterministic fake models
 * and prints a comparison. No network, no API key, same output on every run.
 *
 * <pre>
 *   mvn -q -pl tiergate-core compile exec:java                            # summary
 *   mvn -q -pl tiergate-core compile exec:java -Dexec.args=--per-task   # plus every attempt of the cascade
 * </pre>
 */
public final class Bench {

    /** A routing mode: which tiers have a client. */
    public record Mode(String name, Set<Tier> tiers) {
    }

    public static final List<Mode> MODES = List.of(
            new Mode("cascade", EnumSet.allOf(Tier.class)),
            new Mode("always-LARGE", EnumSet.of(Tier.LARGE)),
            new Mode("always-LOCAL", EnumSet.of(Tier.LOCAL)));

    public record ModeResult(Mode mode, LedgerSummary summary, List<RoutingResult> results) {
    }

    /**
     * @param modes                    PUBLIC tasks, one result per mode
     * @param sensitive                SENSITIVE tasks, routed with every tier configured
     * @param sensitiveResults         per-task results for SENSITIVE tasks
     * @param hostedCallsForSensitive  calls the MID and LARGE fakes received during the SENSITIVE run; must be 0
     */
    public record Report(List<ModeResult> modes, LedgerSummary sensitive, List<RoutingResult> sensitiveResults,
                         int hostedCallsForSensitive) {

        public ModeResult mode(String name) {
            return modes.stream().filter(m -> m.mode().name().equals(name)).findFirst().orElseThrow();
        }
    }

    private Bench() {
    }

    public static void main(String[] args) {
        boolean perTask = List.of(args).contains("--per-task");
        Report report = run();
        print(report, perTask, System.out);
        if (report.hostedCallsForSensitive() != 0) {
            System.err.println("POLICY BREACH: SENSITIVE tasks reached a hosted tier");
            System.exit(1);
        }
    }

    public static Report run() {
        List<BenchCase> all = BenchTasks.all();
        ValidatorRegistry validators = BenchTasks.validators();

        List<ModeResult> modes = new ArrayList<>();
        for (Mode mode : MODES) {
            Fakes fakes = new Fakes(all);
            Ledger ledger = new Ledger(BenchTasks.PRICES);
            List<RoutingResult> results = routeAll(fakes.config(mode.tiers()), validators,
                    BenchTasks.publicCases(), ledger);
            modes.add(new ModeResult(mode, ledger.summary(), results));
        }

        Fakes fakes = new Fakes(all);
        Ledger sensitiveLedger = new Ledger(BenchTasks.PRICES);
        List<RoutingResult> sensitiveResults = routeAll(fakes.config(EnumSet.allOf(Tier.class)), validators,
                BenchTasks.sensitiveCases(), sensitiveLedger);
        int hosted = fakes.mid.calls() + fakes.large.calls();

        return new Report(modes, sensitiveLedger.summary(), sensitiveResults, hosted);
    }

    private static List<RoutingResult> routeAll(RouterConfig config, ValidatorRegistry validators,
                                                List<BenchCase> cases, Ledger ledger) {
        List<RoutingResult> results = new ArrayList<>();
        try (Router router = new Router(config, validators)) {
            for (BenchCase c : cases) {
                RoutingResult r = router.route(c.task());
                ledger.record(r);
                results.add(r);
            }
        }
        return results;
    }

    /** One fresh fake per tier, so call counts are per run. */
    private static final class Fakes {
        final FakeModelClient local;
        final FakeModelClient mid;
        final FakeModelClient large;

        Fakes(List<BenchCase> cases) {
            local = new FakeModelClient("local", BenchTasks.LOCAL_SKILL, cases);
            mid = new FakeModelClient("mid", BenchTasks.MID_SKILL, cases);
            large = new FakeModelClient("large", BenchTasks.LARGE_SKILL, cases);
        }

        RouterConfig config(Set<Tier> tiers) {
            var b = RouterConfig.builder().maxAttempts(6);
            if (tiers.contains(Tier.LOCAL)) {
                b.tier(Tier.LOCAL, local);
            }
            if (tiers.contains(Tier.MID)) {
                b.tier(Tier.MID, mid);
            }
            if (tiers.contains(Tier.LARGE)) {
                b.tier(Tier.LARGE, large);
            }
            return b.build();
        }
    }

    // ---------------------------------------------------------------- output

    static void print(Report report, boolean perTask, PrintStream out) {
        List<BenchCase> pub = BenchTasks.publicCases();
        out.println("tiergate bench: deterministic fake models, illustrative prices (not a real rate card)");
        out.println();
        out.printf("Workload: %d PUBLIC tasks (%s) + %d SENSITIVE tasks%n",
                pub.size(), difficultyMix(pub), BenchTasks.sensitiveCases().size());
        out.printf("Fake skill: LOCAL %d, MID %d, LARGE %d. A fake answers correctly iff skill >= difficulty.%n",
                BenchTasks.LOCAL_SKILL, BenchTasks.MID_SKILL, BenchTasks.LARGE_SKILL);
        out.println("Prices per 1k tokens (in/out): " + BenchTasks.PRICES.stream()
                .map(p -> "%s %s/%s".formatted(p.tier(), p.inputPricePer1k().toPlainString(),
                        p.outputPricePer1k().toPlainString()))
                .collect(Collectors.joining(", ")));
        out.println();

        BigDecimal largeCost = report.mode("always-LARGE").summary().publicCost();
        out.println("PUBLIC tasks");
        out.printf("%-13s %7s %9s %6s %6s %5s %6s %11s %16s%n",
                "mode", "passed", "pass rate", "calls", "LOCAL", "MID", "LARGE", "cost", "vs always-LARGE");
        for (ModeResult m : report.modes()) {
            LedgerSummary s = m.summary();
            out.printf("%-13s %7s %8.1f%% %6d %6d %5d %6d %11s %16s%n",
                    m.mode().name(),
                    s.tasksPassed() + "/" + s.tasks(),
                    s.passRate() * 100,
                    s.calls(),
                    s.callsByTier().getOrDefault(Tier.LOCAL, 0),
                    s.callsByTier().getOrDefault(Tier.MID, 0),
                    s.callsByTier().getOrDefault(Tier.LARGE, 0),
                    money(s.publicCost()),
                    m.mode().name().equals("always-LARGE") ? "baseline" : savingsLabel(largeCost, s.publicCost()));
        }
        out.println();

        LedgerSummary cascade = report.mode("cascade").summary();
        out.printf("Ledger estimate of LARGE-only cost from the cascade's own tokens: %s (savings %s%%)%n",
                money(cascade.largeOnlyEstimate()), cascade.savingsPercent().toPlainString());
        out.println();

        LedgerSummary sens = report.sensitive();
        List<String> failedLocally = report.sensitiveResults().stream()
                .filter(r -> r instanceof RoutingResult.Failed)
                .map(r -> r.task().id())
                .toList();
        out.println("SENSITIVE tasks (LOCAL only, in every mode)");
        out.printf("passed %d/%d, failed on LOCAL and not escalated: %d %s, calls to hosted tiers: %d%n",
                sens.tasksPassed(), sens.tasks(), failedLocally.size(), failedLocally,
                report.hostedCallsForSensitive());

        if (perTask) {
            out.println();
            out.println("Per-task attempts (cascade, then SENSITIVE)");
            List<RoutingResult> rows = new ArrayList<>(report.mode("cascade").results());
            rows.addAll(report.sensitiveResults());
            Map<String, Integer> difficulty = BenchTasks.all().stream()
                    .collect(Collectors.toMap(c -> c.task().id(), BenchCase::difficulty));
            for (RoutingResult r : rows) {
                String end = switch (r) {
                    case RoutingResult.Routed routed -> "-> " + routed.tier();
                    case RoutingResult.Failed failed -> "-> FAILED " + failed.reason();
                };
                out.printf("  %-9s d%d %s%n", r.task().id(), difficulty.get(r.task().id()), end);
                for (Attempt a : r.attempts()) {
                    out.printf("      %s#%d %s%n", a.tier(), a.tryNumber(), a.reason());
                }
            }
        }
    }

    private static String difficultyMix(List<BenchCase> cases) {
        Map<Integer, Long> counts = cases.stream()
                .collect(Collectors.groupingBy(BenchCase::difficulty, TreeMap::new, Collectors.counting()));
        return counts.entrySet().stream()
                .map(e -> "difficulty %d: %d".formatted(e.getKey(), e.getValue()))
                .collect(Collectors.joining(", "));
    }

    private static String money(BigDecimal amount) {
        return "$" + amount.setScale(6, RoundingMode.HALF_UP).toPlainString();
    }

    private static String savingsLabel(BigDecimal baseline, BigDecimal actual) {
        if (baseline.signum() == 0) {
            return "n/a";
        }
        BigDecimal pct = Ledger.savingsPercent(baseline, actual);
        return pct.signum() >= 0 ? pct.toPlainString() + "% cheaper" : pct.negate().toPlainString() + "% dearer";
    }
}
