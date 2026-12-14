package dev.tiergate.server.config;

import dev.tiergate.ledger.Ledger;
import dev.tiergate.model.Tier;
import dev.tiergate.router.Router;
import dev.tiergate.router.RouterConfig;
import dev.tiergate.validate.ValidatorRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires tiergate-core objects from {@link TiergateProperties}. All checks live in the factories. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TiergateProperties.class)
public class TiergateConfiguration {

    private static final Logger log = LoggerFactory.getLogger(TiergateConfiguration.class);

    @Bean
    ValidatorRegistry validatorRegistry(TiergateProperties props) {
        return ValidatorFactory.build(props.validators());
    }

    @Bean
    RouterConfig routerConfig(TiergateProperties props) {
        RouterConfig config = ClientFactory.routerConfig(props);
        logTiers(props, config);
        return config;
    }

    @Bean(destroyMethod = "close")
    Router router(RouterConfig config, ValidatorRegistry validators) {
        return new Router(config, validators);
    }

    @Bean
    Ledger ledger(TiergateProperties props) {
        return ClientFactory.ledger(props);
    }

    /** Model, host and key variable name only; never a key, never a prompt. */
    private static void logTiers(TiergateProperties props, RouterConfig config) {
        for (Tier tier : config.configuredTiers()) {
            var t = props.tiers().get(tier);
            String where = switch (t.kind()) {
                case OPENAI -> "model %s at %s%s".formatted(t.model(), t.endpoint().getHost(),
                        t.apiKeyEnv() == null ? "" : ", key from $" + t.apiKeyEnv());
                case FAKE -> "bench fake, skill " + t.skill();
            };
            log.info("tier {}: {} ({})", tier, where,
                    tier.isHosted() ? "PUBLIC tasks only" : "stays on this machine");
        }
        if (!config.configuredTiers().contains(Tier.LOCAL)) {
            log.warn("No LOCAL tier is configured: every SENSITIVE task will fail with NO_ALLOWED_TIER");
        }
    }
}
