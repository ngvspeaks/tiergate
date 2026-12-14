package dev.tiergate.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.client.ClientConfig;
import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Tier;
import dev.tiergate.router.RouterConfig;
import dev.tiergate.server.config.TiergateProperties.ClientKind;
import dev.tiergate.server.config.TiergateProperties.PriceProperties;
import dev.tiergate.server.config.TiergateProperties.TierProperties;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class ClientFactoryTest {

    private static final URI OLLAMA = URI.create("http://localhost:11434/v1/chat/completions");
    private static final URI HOSTED = URI.create("https://api.example.com/v1/chat/completions");

    private static TierProperties openai(URI endpoint, String model, String keyEnv) {
        return new TierProperties(ClientKind.OPENAI, endpoint, model, keyEnv, null, 0,
                Duration.ofSeconds(30), Duration.ofSeconds(5), null);
    }

    private static TierProperties fake(Integer skill) {
        return new TierProperties(ClientKind.FAKE, null, null, null, skill, 0,
                Duration.ofSeconds(5), Duration.ofSeconds(5), null);
    }

    private static PriceProperties price(String in, String out) {
        return new PriceProperties(in == null ? null : new BigDecimal(in), out == null ? null : new BigDecimal(out));
    }

    private static final Map<Tier, PriceProperties> ALL_PRICES = Map.of(
            Tier.LOCAL, price("0", "0"), Tier.MID, price("0.5", "1.5"), Tier.LARGE, price("5", "15"));

    private static TiergateProperties props(Map<Tier, TierProperties> tiers) {
        return new TiergateProperties(6, tiers, ALL_PRICES, Map.of());
    }

    /** Records the configs it was asked to build, and returns a client that reports remoteness honestly. */
    private static final class Recording implements Function<ClientConfig, ModelClient> {
        final List<ClientConfig> seen = new ArrayList<>();

        @Override
        public ModelClient apply(ClientConfig c) {
            seen.add(c);
            boolean remote = !c.isLoopback();
            return new ModelClient() {
                @Override
                public Completion complete(String prompt) {
                    return new Completion("x", 1, 1);
                }

                @Override
                public boolean isRemote() {
                    return remote;
                }
            };
        }
    }

    private static ConfigException failure(TiergateProperties p) {
        return assertThrows(ConfigException.class, () -> ClientFactory.routerConfig(p, new Recording()));
    }

    // ------------------------------------------------------------ happy paths

    @Test
    void buildsOpenAiTiersWithSettings() {
        Map<Tier, TierProperties> tiers = new EnumMap<>(Tier.class);
        tiers.put(Tier.LOCAL, openai(OLLAMA, "llama3.2", null));
        tiers.put(Tier.LARGE, new TierProperties(ClientKind.OPENAI, HOSTED, "big", "KEY_VAR", null, 2,
                Duration.ofSeconds(40), Duration.ofSeconds(3), 512));
        var rec = new Recording();

        RouterConfig config = ClientFactory.routerConfig(props(tiers), rec);

        assertEquals(List.of(Tier.LOCAL, Tier.LARGE), List.copyOf(config.configuredTiers()));
        assertEquals(3, config.settings(Tier.LARGE).maxCalls());
        // router timeout = HTTP timeout + backstop, so the client's own timeout fires first
        assertEquals(Duration.ofSeconds(40).plus(ClientFactory.ROUTER_BACKSTOP), config.settings(Tier.LARGE).timeout());
        ClientConfig large = rec.seen.get(1);
        assertEquals("big", large.model());
        assertEquals("KEY_VAR", large.apiKeyEnvVar().orElseThrow());
        assertEquals(Duration.ofSeconds(3), large.connectTimeout());
        assertEquals(512, large.maxOutputTokens().orElseThrow());
    }

    @Test
    void buildsFakeTiers() {
        RouterConfig config = ClientFactory.routerConfig(props(Map.of(Tier.LOCAL, fake(1), Tier.MID, fake(2))));
        assertEquals(List.of(Tier.LOCAL, Tier.MID), List.copyOf(config.configuredTiers()));
        assertFalse(config.client(Tier.LOCAL).orElseThrow().isRemote());
    }

    // ------------------------------------------------------------ errors name the property

    @Test
    void remoteEndpointOnLocalIsRefused() {
        ConfigException e = failure(props(Map.of(Tier.LOCAL, openai(HOSTED, "m", null))));
        assertEquals("tiergate.tiers.local.endpoint", e.property());
        assertTrue(e.getMessage().contains("tier LOCAL must stay on this machine"), e.getMessage());
    }

    @Test
    void plainHttpToRemoteHostIsRefused() {
        ConfigException e = failure(props(Map.of(Tier.MID,
                openai(URI.create("http://api.example.com/v1/chat/completions"), "m", null))));
        assertEquals("tiergate.tiers.mid.endpoint", e.property());
        assertTrue(e.getMessage().contains("must use https"), e.getMessage());
    }

    @Test
    void unsetKeyVariableIsNamedButNoValueShown() {
        String var = "TIERGATE_CONFIG_TEST_VAR_THAT_IS_NOT_SET";
        var e = assertThrows(ConfigException.class, () -> ClientFactory.routerConfig(
                props(Map.of(Tier.MID, openai(HOSTED, "m", var)))));   // real client, real env lookup
        assertEquals("tiergate.tiers.mid.api-key-env: environment variable " + var + " is not set", e.getMessage());
    }

    @Test
    void requiredFieldsAndKinds() {
        assertEquals("tiergate.tiers: at least one tier is required", failure(props(Map.of())).getMessage());
        assertEquals("tiergate.tiers.local.endpoint", failure(props(Map.of(Tier.LOCAL, openai(null, "m", null)))).property());
        assertEquals("tiergate.tiers.local.model", failure(props(Map.of(Tier.LOCAL, openai(OLLAMA, " ", null)))).property());
        assertEquals("tiergate.tiers.local.skill", failure(props(Map.of(Tier.LOCAL, fake(null)))).property());
        assertEquals("tiergate.tiers.local.skill", failure(props(Map.of(Tier.LOCAL, fake(0)))).property());
    }

    @Test
    void fieldsOfTheOtherKindAreIgnoredSoProfilesCanSwitchKinds() {
        // A profile overlay inherits the base file's fields: fake keeps endpoint/model, openai keeps skill.
        var openaiWithSkill = new TierProperties(ClientKind.OPENAI, OLLAMA, "m", null, 2, 0,
                Duration.ofSeconds(1), Duration.ofSeconds(1), null);
        var fakeWithEndpoint = new TierProperties(ClientKind.FAKE, OLLAMA, "m", "SOME_VAR", 1, 0,
                Duration.ofSeconds(1), Duration.ofSeconds(1), null);
        assertEquals(List.of(Tier.LOCAL, Tier.MID), List.copyOf(ClientFactory.routerConfig(
                props(Map.of(Tier.LOCAL, fakeWithEndpoint, Tier.MID, openaiWithSkill)), new Recording())
                .configuredTiers()));
    }

    @Test
    void invalidSettings() {
        assertEquals("tiergate.tiers.local", failure(props(Map.of(Tier.LOCAL,
                new TierProperties(ClientKind.FAKE, null, null, null, 1, -1, Duration.ofSeconds(1),
                        Duration.ofSeconds(1), null)))).property());
        assertEquals("tiergate.max-attempts", failure(new TiergateProperties(0,
                Map.of(Tier.LOCAL, fake(1)), ALL_PRICES, Map.of())).property());
    }

    // ------------------------------------------------------------ prices

    @Test
    void ledgerNeedsLargeAndEveryConfiguredTierPriced() {
        var noLarge = new TiergateProperties(6, Map.of(Tier.LOCAL, fake(1)),
                Map.of(Tier.LOCAL, price("0", "0")), Map.of());
        assertEquals("tiergate.prices.large", assertThrows(ConfigException.class, () -> ClientFactory.ledger(noLarge)).property());

        var unpriced = new TiergateProperties(6, Map.of(Tier.LOCAL, fake(1), Tier.MID, fake(2)),
                Map.of(Tier.LOCAL, price("0", "0"), Tier.LARGE, price("5", "15")), Map.of());
        var e = assertThrows(ConfigException.class, () -> ClientFactory.ledger(unpriced));
        assertEquals("tiergate.prices.mid: tier MID is configured but has no price", e.getMessage());

        var halfPrice = new TiergateProperties(6, Map.of(), Map.of(Tier.LARGE, price("5", null)), Map.of());
        assertEquals("tiergate.prices.large", assertThrows(ConfigException.class, () -> ClientFactory.ledger(halfPrice)).property());

        var negative = new TiergateProperties(6, Map.of(), Map.of(Tier.LARGE, price("-1", "1")), Map.of());
        assertEquals("tiergate.prices.large", assertThrows(ConfigException.class, () -> ClientFactory.ledger(negative)).property());
    }

    @Test
    void largePriceAloneIsEnoughWithoutLargeTier() {
        var p = new TiergateProperties(6, Map.of(Tier.LOCAL, fake(1)),
                Map.of(Tier.LOCAL, price("0", "0"), Tier.LARGE, price("5", "15")), Map.of());
        assertEquals(0, ClientFactory.ledger(p).summary().tasks());
    }
}
