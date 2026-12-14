package dev.tiergate.router;

import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Tier;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Which client serves each tier, with what retry and timeout settings, and the overall
 * cap on calls per task. A tier with no client is simply skipped.
 */
public final class RouterConfig {

    private final Map<Tier, ModelClient> clients;
    private final Map<Tier, TierSettings> settings;
    private final int maxAttempts;

    private RouterConfig(Map<Tier, ModelClient> clients, Map<Tier, TierSettings> settings, int maxAttempts) {
        this.clients = Collections.unmodifiableMap(new EnumMap<>(clients));
        this.settings = Collections.unmodifiableMap(new EnumMap<>(settings));
        this.maxAttempts = maxAttempts;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Tiers that have a client, cheapest first. */
    public SortedSet<Tier> configuredTiers() {
        return Collections.unmodifiableSortedSet(new TreeSet<>(clients.keySet()));
    }

    public Optional<ModelClient> client(Tier tier) {
        return Optional.ofNullable(clients.get(tier));
    }

    public TierSettings settings(Tier tier) {
        return settings.getOrDefault(tier, TierSettings.DEFAULT);
    }

    /** Most model calls the router will make for one task, across all tiers and retries. */
    public int maxAttempts() {
        return maxAttempts;
    }

    public static final class Builder {
        private final Map<Tier, ModelClient> clients = new EnumMap<>(Tier.class);
        private final Map<Tier, TierSettings> settings = new EnumMap<>(Tier.class);
        private int maxAttempts = 6;

        public Builder tier(Tier tier, ModelClient client) {
            return tier(tier, client, TierSettings.DEFAULT);
        }

        /**
         * @throws IllegalArgumentException if a remote client is put on a tier that is not hosted
         */
        public Builder tier(Tier tier, ModelClient client, TierSettings tierSettings) {
            Objects.requireNonNull(tier, "tier");
            Objects.requireNonNull(client, "client");
            if (client.isRemote() && !tier.isHosted()) {
                throw new IllegalArgumentException(
                        "tier " + tier + " must stay on this machine, but its client is remote: " + client);
            }
            clients.put(tier, client);
            settings.put(tier, Objects.requireNonNull(tierSettings, "tierSettings"));
            return this;
        }

        public Builder maxAttempts(int maxAttempts) {
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("maxAttempts must be >= 1");
            }
            this.maxAttempts = maxAttempts;
            return this;
        }

        public RouterConfig build() {
            return new RouterConfig(clients, settings, maxAttempts);
        }
    }
}
