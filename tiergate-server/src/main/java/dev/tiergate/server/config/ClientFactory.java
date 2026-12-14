package dev.tiergate.server.config;

import dev.tiergate.bench.BenchTasks;
import dev.tiergate.bench.FakeModelClient;
import dev.tiergate.client.ClientConfig;
import dev.tiergate.client.OpenAiCompatibleClient;
import dev.tiergate.ledger.Ledger;
import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Tier;
import dev.tiergate.model.TierConfig;
import dev.tiergate.router.RouterConfig;
import dev.tiergate.router.TierSettings;
import dev.tiergate.server.config.TiergateProperties.PriceProperties;
import dev.tiergate.server.config.TiergateProperties.TierProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Builds the {@link RouterConfig} and {@link Ledger} from {@code tiergate.tiers.*} and
 * {@code tiergate.prices.*}. No Spring types used.
 */
public final class ClientFactory {

    /** Extra time the router waits beyond the HTTP timeout, so the client's own timeout fires first. */
    static final Duration ROUTER_BACKSTOP = Duration.ofSeconds(5);

    private ClientFactory() {
    }

    /** @throws ConfigException naming the first bad property */
    public static RouterConfig routerConfig(TiergateProperties p) {
        return routerConfig(p, ClientFactory::openAiClient);
    }

    /** Client construction is injectable so tests need neither a server nor real env vars. */
    static RouterConfig routerConfig(TiergateProperties p, Function<ClientConfig, ModelClient> openAi) {
        if (p.tiers().isEmpty()) {
            throw new ConfigException("tiergate.tiers", "at least one tier is required");
        }
        RouterConfig.Builder builder = RouterConfig.builder();
        try {
            builder.maxAttempts(p.maxAttempts());
        } catch (IllegalArgumentException e) {
            throw new ConfigException("tiergate.max-attempts", e.getMessage());
        }
        for (Map.Entry<Tier, TierProperties> e : p.tiers().entrySet()) {
            Tier tier = e.getKey();
            String at = "tiergate.tiers." + key(tier);
            TierProperties t = e.getValue();
            ModelClient client = client(at, t, openAi);
            TierSettings settings = settings(at, t);
            try {
                builder.tier(tier, client, settings);
            } catch (IllegalArgumentException ex) {
                throw new ConfigException(at + ".endpoint", ex.getMessage());
            }
        }
        return builder.build();
    }

    /** @throws ConfigException if LARGE or any configured tier has no price */
    public static Ledger ledger(TiergateProperties p) {
        List<TierConfig> prices = new ArrayList<>();
        for (Map.Entry<Tier, PriceProperties> e : p.prices().entrySet()) {
            String at = "tiergate.prices." + key(e.getKey());
            PriceProperties price = e.getValue();
            if (price.input() == null || price.output() == null) {
                throw new ConfigException(at, "needs both input and output (price per 1,000 tokens)");
            }
            try {
                prices.add(new TierConfig(e.getKey(), price.input(), price.output()));
            } catch (IllegalArgumentException ex) {
                throw new ConfigException(at, ex.getMessage());
            }
        }
        if (!p.prices().containsKey(Tier.LARGE)) {
            throw new ConfigException("tiergate.prices.large",
                    "is required: savings are reported against an always-LARGE baseline");
        }
        for (Tier tier : p.tiers().keySet()) {
            if (!p.prices().containsKey(tier)) {
                throw new ConfigException("tiergate.prices." + key(tier), "tier " + tier + " is configured but has no price");
            }
        }
        return new Ledger(prices);
    }

    private static ModelClient client(String at, TierProperties t, Function<ClientConfig, ModelClient> openAi) {
        return switch (t.kind()) {
            case OPENAI -> {
                if (t.endpoint() == null) {
                    throw new ConfigException(at + ".endpoint", "is required");
                }
                if (t.model() == null || t.model().isBlank()) {
                    throw new ConfigException(at + ".model", "is required");
                }
                // skill is ignored here, like endpoint is for kind: fake, so profiles can switch kinds.
                ClientConfig config;
                try {
                    config = new ClientConfig(t.endpoint(), t.model(), Optional.ofNullable(t.apiKeyEnv()),
                            t.connectTimeout(), t.timeout(), Optional.ofNullable(t.maxOutputTokens()));
                } catch (IllegalArgumentException e) {
                    throw new ConfigException(at + ".endpoint", e.getMessage());
                }
                try {
                    yield openAi.apply(config);
                } catch (IllegalStateException e) {
                    // e.g. "environment variable X is not set": names the variable, never a value
                    throw new ConfigException(at + ".api-key-env", e.getMessage());
                }
            }
            case FAKE -> {
                if (t.skill() == null || t.skill() < 1) {
                    throw new ConfigException(at + ".skill", "kind: fake needs a skill of 1 or more");
                }
                // endpoint, model and api-key-env are ignored here: a profile that switches a tier
                // to kind: fake still inherits them from the base application.yml.
                yield new FakeModelClient(key(t.kind()) + "-" + t.skill(), t.skill(), BenchTasks.all());
            }
        };
    }

    private static TierSettings settings(String at, TierProperties t) {
        try {
            Duration routerTimeout = t.kind() == TiergateProperties.ClientKind.OPENAI
                    ? t.timeout().plus(ROUTER_BACKSTOP)
                    : t.timeout();
            return TierSettings.of(t.retries(), routerTimeout);
        } catch (IllegalArgumentException e) {
            throw new ConfigException(at, e.getMessage());
        }
    }

    private static ModelClient openAiClient(ClientConfig config) {
        return new OpenAiCompatibleClient(config);
    }

    private static String key(Enum<?> e) {
        return e.name().toLowerCase();
    }
}
