package dev.tiergate.server.api;

import dev.tiergate.ledger.Ledger;
import dev.tiergate.ledger.LedgerEntry;
import dev.tiergate.ledger.LedgerSummary;
import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Tier;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only view of the cost ledger. Metadata only: no prompts, no answers. */
@RestController
@RequestMapping("/v1/ledger")
class LedgerController {

    static final int MAX_ENTRIES = 1_000;

    private final Ledger ledger;

    LedgerController(Ledger ledger) {
        this.ledger = ledger;
    }

    /** Money values are decimal strings. */
    record SummaryView(int tasks, int tasksPassed, double passRate, int calls, Map<Tier, Integer> callsByTier,
                       String totalCost, String sensitiveCost, String publicCost, String largeOnlyEstimate,
                       String savingsPercent) {

        static SummaryView of(LedgerSummary s) {
            Map<Tier, Integer> byTier = new EnumMap<>(Tier.class); // LOCAL, MID, LARGE order
            byTier.putAll(s.callsByTier());
            return new SummaryView(s.tasks(), s.tasksPassed(), s.passRate(), s.calls(), byTier,
                    TaskResponse.money(s.totalCost()), TaskResponse.money(s.sensitiveCost()),
                    TaskResponse.money(s.publicCost()), TaskResponse.money(s.largeOnlyEstimate()),
                    s.savingsPercent().toPlainString());
        }
    }

    record EntryView(String taskId, Sensitivity sensitivity, Tier tier, int tryNumber, LedgerEntry.Outcome outcome,
                     String reason, int inputTokens, int outputTokens, String cost, long latencyMs) {

        static EntryView of(LedgerEntry e) {
            return new EntryView(e.taskId(), e.sensitivity(), e.tier(), e.tryNumber(), e.outcome(), e.reason(),
                    e.inputTokens(), e.outputTokens(), TaskResponse.money(e.cost()), e.latency().toMillis());
        }
    }

    @GetMapping("/summary")
    SummaryView summary() {
        return SummaryView.of(ledger.summary());
    }

    /** The most recent calls, oldest first. {@code limit} is clamped to 1..1000. */
    @GetMapping("/entries")
    Map<String, List<EntryView>> entries(@RequestParam(defaultValue = "100") int limit) {
        int n = Math.clamp(limit, 1, MAX_ENTRIES);
        List<LedgerEntry> all = ledger.entries();
        return Map.of("entries", all.subList(Math.max(0, all.size() - n), all.size()).stream()
                .map(EntryView::of).toList());
    }
}
