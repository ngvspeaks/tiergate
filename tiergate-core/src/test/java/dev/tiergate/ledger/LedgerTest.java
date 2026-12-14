package dev.tiergate.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.tiergate.ledger.LedgerEntry.Outcome;
import dev.tiergate.model.Completion;
import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Task;
import dev.tiergate.model.TaskType;
import dev.tiergate.model.Tier;
import dev.tiergate.model.TierConfig;
import dev.tiergate.router.Attempt;
import dev.tiergate.router.RoutingResult;
import dev.tiergate.validate.Verdict;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Prices are illustrative, per 1,000 tokens, not any provider's rate card:
 * LOCAL 0.01 in / 0.02 out, MID 0.50 / 1.50, LARGE 3.00 / 15.00.
 */
class LedgerTest {

    private static final List<TierConfig> PRICES = List.of(
            TierConfig.of(Tier.LOCAL, "0.01", "0.02"),
            TierConfig.of(Tier.MID, "0.50", "1.50"),
            TierConfig.of(Tier.LARGE, "3.00", "15.00"));
    private static final Duration MS = Duration.ofMillis(1);
    private static final Verdict BAD = Verdict.fail("nope");

    private static Task task(String id, Sensitivity s) {
        return new Task(id, TaskType.FREE_TEXT, "prompt " + id, s, "v");
    }

    private static Attempt.Passed passed(Tier tier, int in, int out) {
        return new Attempt.Passed(tier, 1, new Completion("x", in, out), MS);
    }

    private static Attempt.Rejected rejected(Tier tier, int in, int out) {
        return new Attempt.Rejected(tier, 1, new Completion("x", in, out), BAD, MS);
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> "expected " + expected + " got " + actual);
    }

    /** Four tasks covering escalation, first-tier pass, full failure, and a SENSITIVE task. */
    private static Ledger scenario() {
        Ledger ledger = new Ledger(PRICES);
        // A: LOCAL rejected (100,50) = 0.002; MID passed (100,40) = 0.05 + 0.06 = 0.11. Task cost 0.112.
        //    LARGE-only estimate: final call (100,40) at LARGE = 0.30 + 0.60 = 0.90
        Task a = task("A", Sensitivity.PUBLIC);
        ledger.record(new RoutingResult.Routed(a, Tier.MID, new Completion("x", 100, 40),
                List.of(rejected(Tier.LOCAL, 100, 50), passed(Tier.MID, 100, 40))));
        // B: LOCAL passed (200,100) = 0.002 + 0.002 = 0.004. Estimate: 0.60 + 1.50 = 2.10
        Task b = task("B", Sensitivity.PUBLIC);
        ledger.record(new RoutingResult.Routed(b, Tier.LOCAL, new Completion("x", 200, 100),
                List.of(passed(Tier.LOCAL, 200, 100))));
        // C: LOCAL errored = 0; MID rejected (100,10) = 0.05 + 0.015 = 0.065;
        //    LARGE rejected (100,20) = 0.30 + 0.30 = 0.60. Task cost 0.665.
        //    Estimate: last billed call (100,20) at LARGE = 0.60
        Task c = task("C", Sensitivity.PUBLIC);
        ledger.record(new RoutingResult.Failed(c, RoutingResult.Reason.ALL_TIERS_FAILED, List.of(
                new Attempt.Errored(Tier.LOCAL, 1, "HTTP 503", MS),
                rejected(Tier.MID, 100, 10),
                rejected(Tier.LARGE, 100, 20))));
        // D (SENSITIVE): LOCAL passed (500,200) = 0.005 + 0.004 = 0.009. Not in the LARGE comparison.
        Task d = task("D", Sensitivity.SENSITIVE);
        ledger.record(new RoutingResult.Routed(d, Tier.LOCAL, new Completion("x", 500, 200),
                List.of(passed(Tier.LOCAL, 500, 200))));
        return ledger;
    }

    @Test
    void summaryTotals() {
        LedgerSummary s = scenario().summary();

        assertEquals(4, s.tasks());
        assertEquals(3, s.tasksPassed());
        assertEquals(0.75, s.passRate());
        assertEquals(7, s.calls());
        assertEquals(Map.of(Tier.LOCAL, 4, Tier.MID, 2, Tier.LARGE, 1), s.callsByTier());

        assertMoney("0.781", s.publicCost());        // 0.112 + 0.004 + 0.665
        assertMoney("0.009", s.sensitiveCost());
        assertMoney("0.790", s.totalCost());
        assertMoney("3.60", s.largeOnlyEstimate());  // 0.90 + 2.10 + 0.60
        // (3.60 - 0.781) / 3.60 * 100 = 78.3055... -> 78.31
        assertEquals(new BigDecimal("78.31"), s.savingsPercent());
    }

    @Test
    void entriesRecordEveryCallWithTokensCostAndOutcome() {
        List<LedgerEntry> entries = scenario().entries();

        assertEquals(7, entries.size());
        assertEquals(List.of(Outcome.REJECTED, Outcome.PASSED, Outcome.PASSED,
                        Outcome.ERRORED, Outcome.REJECTED, Outcome.REJECTED, Outcome.PASSED),
                entries.stream().map(LedgerEntry::outcome).toList());

        LedgerEntry midPass = entries.get(1);
        assertEquals("A", midPass.taskId());
        assertEquals(Tier.MID, midPass.tier());
        assertEquals(100, midPass.inputTokens());
        assertEquals(40, midPass.outputTokens());
        assertMoney("0.11", midPass.cost());
        assertEquals("ok", midPass.reason());

        LedgerEntry error = entries.get(3);
        assertEquals(0, error.inputTokens() + error.outputTokens());
        assertMoney("0", error.cost());
        assertEquals("call failed: HTTP 503", error.reason());

        assertEquals("validation failed: nope", entries.get(0).reason());
    }

    @Test
    void taskWithNoAnswerAddsNothingToTheEstimate() {
        Ledger ledger = new Ledger(PRICES);
        ledger.record(new RoutingResult.Failed(task("E", Sensitivity.PUBLIC), RoutingResult.Reason.ALL_TIERS_FAILED,
                List.of(new Attempt.TimedOut(Tier.LOCAL, 1, MS))));

        LedgerSummary s = ledger.summary();
        assertMoney("0", s.largeOnlyEstimate());
        assertEquals(new BigDecimal("0.00"), s.savingsPercent());
        assertEquals(0.0, s.passRate());
    }

    @Test
    void cascadeThatCostsMoreShowsNegativeSavings() {
        assertEquals(new BigDecimal("-50.00"), Ledger.savingsPercent(new BigDecimal("1.00"), new BigDecimal("1.50")));
        assertEquals(new BigDecimal("100.00"), Ledger.savingsPercent(new BigDecimal("2"), BigDecimal.ZERO));
        assertEquals(new BigDecimal("0.00"), Ledger.savingsPercent(BigDecimal.ZERO, BigDecimal.ONE));
    }

    @Test
    void emptyLedgerSummarisesToZero() {
        LedgerSummary s = new Ledger(PRICES).summary();
        assertEquals(0, s.tasks());
        assertEquals(0, s.calls());
        assertMoney("0", s.totalCost());
        assertEquals(new BigDecimal("0.00"), s.savingsPercent());
    }

    @Test
    void manyTinyCostsSumExactly() {
        // 1,000 MID calls of (1 in, 1 out): each 0.0005 + 0.0015 = 0.002, total exactly 2.
        // With double arithmetic this sum drifts; with BigDecimal it must not.
        Ledger ledger = new Ledger(PRICES);
        for (int i = 0; i < 1_000; i++) {
            ledger.record(new RoutingResult.Routed(task("m" + i, Sensitivity.PUBLIC), Tier.MID,
                    new Completion("x", 1, 1), List.of(passed(Tier.MID, 1, 1))));
        }
        assertEquals(new BigDecimal("2.000000"), ledger.summary().publicCost().setScale(6));
        assertMoney("2", ledger.summary().publicCost());
    }

    @Test
    void retriesAreSeparateEntries() {
        Ledger ledger = new Ledger(PRICES);
        List<LedgerEntry> added = ledger.record(new RoutingResult.Routed(task("R", Sensitivity.PUBLIC), Tier.LOCAL, new Completion("x", 1, 1),
                List.of(new Attempt.Errored(Tier.LOCAL, 1, "HTTP 503", MS),
                        new Attempt.TimedOut(Tier.LOCAL, 2, MS),
                        new Attempt.Passed(Tier.LOCAL, 3, new Completion("x", 1, 1), MS))));
        assertEquals(List.of(1, 2, 3), ledger.entries().stream().map(LedgerEntry::tryNumber).toList());
        assertEquals(ledger.entries(), added);
        assertEquals(List.of(Outcome.ERRORED, Outcome.TIMED_OUT, Outcome.PASSED),
                ledger.entries().stream().map(LedgerEntry::outcome).toList());
        assertEquals(3, ledger.summary().calls());
        assertEquals(1, ledger.summary().tasks());
    }

    @Test
    void pricingMustIncludeLargeAndNoDuplicates() {
        assertThrows(IllegalArgumentException.class,
                () -> new Ledger(List.of(TierConfig.of(Tier.LOCAL, "0", "0"))));
        assertThrows(IllegalArgumentException.class,
                () -> new Ledger(List.of(TierConfig.of(Tier.LARGE, "1", "1"), TierConfig.of(Tier.LARGE, "2", "2"))));
    }

    @Test
    void billedCallOnUnpricedTierIsRejectedAndNothingIsRecorded() {
        Ledger ledger = new Ledger(List.of(TierConfig.of(Tier.LARGE, "3", "15")));
        var result = new RoutingResult.Routed(task("F", Sensitivity.PUBLIC), Tier.MID, new Completion("x", 1, 1),
                List.of(passed(Tier.MID, 1, 1)));

        assertThrows(IllegalStateException.class, () -> ledger.record(result));
        assertEquals(0, ledger.summary().tasks());
    }
}
