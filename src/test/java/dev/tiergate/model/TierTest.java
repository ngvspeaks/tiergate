package dev.tiergate.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class TierTest {

    @Test
    void escalationOrderIsLocalMidLarge() {
        assertEquals(Optional.of(Tier.MID), Tier.LOCAL.next());
        assertEquals(Optional.of(Tier.LARGE), Tier.MID.next());
        assertEquals(Optional.empty(), Tier.LARGE.next());
    }

    @Test
    void onlyLocalStaysOnTheMachine() {
        assertFalse(Tier.LOCAL.isHosted());
        assertTrue(Tier.MID.isHosted());
        assertTrue(Tier.LARGE.isHosted());
    }
}
