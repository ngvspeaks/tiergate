package dev.tiergate.router;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Tier;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RouterConfigTest {

    /** A mock that claims to talk to a remote server, and counts calls it should never get. */
    private static final class RemoteMock implements ModelClient {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public Completion complete(String prompt) {
            calls.incrementAndGet();
            throw new AssertionError("remote mock must not be called");
        }

        @Override
        public boolean isRemote() {
            return true;
        }
    }

    @Test
    void remoteClientIsRefusedOnLocalTier() {
        var remote = new RemoteMock();
        var e = assertThrows(IllegalArgumentException.class, () -> RouterConfig.builder().tier(Tier.LOCAL, remote));
        assertTrue(e.getMessage().startsWith("tier LOCAL must stay on this machine"), e.getMessage());
        assertEquals(0, remote.calls.get());
    }

    @Test
    void remoteClientIsAllowedOnHostedTiers() {
        var remote = new RemoteMock();
        RouterConfig config = RouterConfig.builder().tier(Tier.MID, remote).tier(Tier.LARGE, remote).build();
        assertEquals(List.of(Tier.MID, Tier.LARGE), List.copyOf(config.configuredTiers()));
    }

    @Test
    void configuredTiersAreCheapestFirstAndSettingsDefault() {
        ModelClient c = p -> new Completion("x", 1, 1);
        RouterConfig config = RouterConfig.builder()
                .tier(Tier.LARGE, c)
                .tier(Tier.LOCAL, c, TierSettings.of(2, Duration.ofSeconds(1)))
                .build();
        assertEquals(List.of(Tier.LOCAL, Tier.LARGE), List.copyOf(config.configuredTiers()));
        assertEquals(3, config.settings(Tier.LOCAL).maxCalls());
        assertEquals(TierSettings.DEFAULT, config.settings(Tier.MID));
        assertTrue(config.client(Tier.MID).isEmpty());
    }

    @Test
    void rejectsInvalidSettings() {
        assertThrows(IllegalArgumentException.class, () -> RouterConfig.builder().maxAttempts(0));
        assertThrows(IllegalArgumentException.class, () -> TierSettings.of(-1, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> TierSettings.of(0, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> TierSettings.of(0, Duration.ofSeconds(-1)));
        assertThrows(NullPointerException.class, () -> TierSettings.of(0, null));
    }
}
