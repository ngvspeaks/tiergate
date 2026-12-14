package dev.tiergate.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class TierConfigTest {

    // Illustrative prices only; not any provider's real rate card.
    private final TierConfig config = TierConfig.of(Tier.MID, "0.50", "1.50");

    @Test
    void costIsExactPerThousandTokens() {
        // 1000 in * 0.50/1k + 2000 out * 1.50/1k = 0.50 + 3.00
        assertEquals(0, new BigDecimal("3.50").compareTo(config.cost(1000, 2000)));
    }

    @Test
    void costHandlesSmallCountsWithoutRounding() {
        // 3 in * 0.50/1k + 7 out * 1.50/1k = 0.0015 + 0.0105
        assertEquals(0, new BigDecimal("0.012").compareTo(config.cost(3, 7)));
    }

    @Test
    void costOfCompletionMatchesTokenCounts() {
        Completion c = new Completion("ok", 250, 100);
        assertEquals(config.cost(250, 100), config.cost(c));
    }

    @Test
    void zeroTokensCostNothing() {
        assertEquals(0, BigDecimal.ZERO.compareTo(config.cost(0, 0)));
    }

    @Test
    void rejectsNegativeInputs() {
        assertThrows(IllegalArgumentException.class, () -> TierConfig.of(Tier.LOCAL, "-0.1", "0"));
        assertThrows(IllegalArgumentException.class, () -> config.cost(-1, 0));
    }
}
