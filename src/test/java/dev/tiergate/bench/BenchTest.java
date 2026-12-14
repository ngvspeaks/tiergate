package dev.tiergate.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.ledger.LedgerSummary;
import dev.tiergate.model.Tier;
import dev.tiergate.router.RoutingResult;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Properties of the bench run. Expected values are derived from the fixtures,
 * not copied from bench output.
 */
class BenchTest {

    private static Bench.Report report;

    @BeforeAll
    static void runOnce() {
        report = Bench.run();
    }

    private static long publicCasesWithDifficultyAtMost(int skill) {
        return BenchTasks.publicCases().stream().filter(c -> c.difficulty() <= skill).count();
    }

    @Test
    void sensitiveTasksNeverReachHostedTiers() {
        assertEquals(0, report.hostedCallsForSensitive());
        report.sensitiveResults().forEach(r ->
                r.attempts().forEach(a -> assertEquals(Tier.LOCAL, a.tier(), r.task().id())));
    }

    @Test
    void sensitiveTasksBeyondLocalSkillFailInsteadOfEscalating() {
        List<String> expectedFailures = BenchTasks.sensitiveCases().stream()
                .filter(c -> c.difficulty() > BenchTasks.LOCAL_SKILL)
                .map(c -> c.task().id())
                .toList();
        List<String> failed = report.sensitiveResults().stream()
                .filter(r -> r instanceof RoutingResult.Failed f
                        && f.reason() == RoutingResult.Reason.SENSITIVE_LOCAL_FAILED)
                .map(r -> r.task().id())
                .toList();
        assertEquals(expectedFailures, failed);
    }

    @Test
    void passRatesFollowSkillLevels() {
        assertEquals(publicCasesWithDifficultyAtMost(BenchTasks.LARGE_SKILL),
                report.mode("cascade").summary().tasksPassed());
        assertEquals(publicCasesWithDifficultyAtMost(BenchTasks.LARGE_SKILL),
                report.mode("always-LARGE").summary().tasksPassed());
        assertEquals(publicCasesWithDifficultyAtMost(BenchTasks.LOCAL_SKILL),
                report.mode("always-LOCAL").summary().tasksPassed());
    }

    @Test
    void cascadeCallsMatchDifficulty() {
        // A task of difficulty d is tried on min(d, 3) tiers before it passes or runs out.
        int expected = BenchTasks.publicCases().stream().mapToInt(c -> Math.min(c.difficulty(), 3)).sum();
        assertEquals(expected, report.mode("cascade").summary().calls());
    }

    @Test
    void cascadeIsCheaperThanAlwaysLargeAtTheSamePassRate() {
        LedgerSummary cascade = report.mode("cascade").summary();
        LedgerSummary large = report.mode("always-LARGE").summary();
        assertEquals(large.tasksPassed(), cascade.tasksPassed());
        assertTrue(cascade.publicCost().compareTo(large.publicCost()) < 0);
    }

    @Test
    void ledgerEstimateMatchesMeasuredAlwaysLarge() {
        // The fakes give the same answer text on every tier that passes, so the cascade's
        // final tokens priced at LARGE rates must equal what LARGE-only actually cost.
        assertEquals(0, report.mode("cascade").summary().largeOnlyEstimate()
                .compareTo(report.mode("always-LARGE").summary().publicCost()));
    }

    @Test
    void isDeterministic() {
        Bench.Report again = Bench.run();
        for (Bench.Mode mode : Bench.MODES) {
            assertEquals(report.mode(mode.name()).summary(), again.mode(mode.name()).summary());
        }
    }

    @Test
    void printedReportNeverContainsPrompts() {
        var bytes = new ByteArrayOutputStream();
        Bench.print(report, true, new PrintStream(bytes, true, StandardCharsets.UTF_8));
        String out = bytes.toString(StandardCharsets.UTF_8);

        assertTrue(out.contains("baseline"));
        assertTrue(out.contains("calls to hosted tiers: 0"));
        for (BenchCase c : BenchTasks.all()) {
            String body = c.task().prompt().lines().reduce((a, b) -> b).orElseThrow();
            assertFalse(out.contains(body), "prompt text of " + c.task().id() + " leaked into output");
        }
    }
}
