package dev.tiergate.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.ledger.Ledger;
import dev.tiergate.model.Tier;
import dev.tiergate.router.RouterConfig;
import dev.tiergate.validate.ValidatorRegistry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.context.annotation.UserConfigurations;

/** Binds properties the way application.yml would, without starting a web server. */
class ConfigBindingTest {

    private static final String[] MINIMAL = {
            "tiergate.tiers.local.kind=fake",
            "tiergate.tiers.local.skill=1",
            "tiergate.prices.local.input=0",
            "tiergate.prices.local.output=0",
            "tiergate.prices.large.input=0.005",
            "tiergate.prices.large.output=0.015",
            "tiergate.validators.label.type=regex",
            "tiergate.validators.label.pattern=yes|no",
    };

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(UserConfigurations.of(TiergateConfiguration.class));

    @Test
    void bindsKebabCaseKeysEnumsAndDurations() {
        runner.withPropertyValues(MINIMAL)
                .withPropertyValues(
                        "tiergate.max-attempts=4",
                        "tiergate.tiers.local.retries=2",
                        "tiergate.tiers.local.timeout=7s",
                        "tiergate.validators.shape.type=json-shape",
                        "tiergate.validators.shape.fields.total=NUMBER",
                        "tiergate.validators.both.type=all-of",
                        "tiergate.validators.both.of=shape,label")
                .run(ctx -> {
                    assertFalse(ctx.getStartupFailure() != null, () -> String.valueOf(ctx.getStartupFailure()));
                    RouterConfig config = ctx.getBean(RouterConfig.class);
                    assertEquals(4, config.maxAttempts());
                    assertEquals(List.of(Tier.LOCAL), List.copyOf(config.configuredTiers()));
                    assertEquals(3, config.settings(Tier.LOCAL).maxCalls());
                    assertEquals(Duration.ofSeconds(7), config.settings(Tier.LOCAL).timeout());

                    ValidatorRegistry v = ctx.getBean(ValidatorRegistry.class);
                    assertTrue(v.get("shape").validate("{\"total\":1}").pass());
                    assertFalse(v.get("both").validate("{\"total\":1}").pass());
                    assertNotNull(ctx.getBean(Ledger.class));
                });
    }

    @Test
    void configErrorStopsStartupAndIsAnalysed() {
        runner.withPropertyValues(MINIMAL)
                .withPropertyValues("tiergate.tiers.local.kind=openai",
                        "tiergate.tiers.local.endpoint=https://api.example.com/v1/chat/completions",
                        "tiergate.tiers.local.model=m")
                .run(ctx -> {
                    Throwable failure = ctx.getStartupFailure();
                    assertNotNull(failure);
                    ConfigException cause = rootConfigException(failure);
                    assertEquals("tiergate.tiers.local.endpoint", cause.property());

                    FailureAnalysis analysis = new ConfigFailureAnalyzer().analyze(failure);
                    assertNotNull(analysis);
                    assertTrue(analysis.getDescription().startsWith(
                            "Invalid tiergate configuration: tiergate.tiers.local.endpoint: tier LOCAL must stay"),
                            analysis.getDescription());
                    assertTrue(analysis.getAction().contains("'tiergate.tiers.local.endpoint'"), analysis.getAction());
                });
    }

    @Test
    void unknownFieldTypeIsABindingErrorNamingTheProperty() {
        runner.withPropertyValues(MINIMAL)
                .withPropertyValues("tiergate.validators.bad.type=json-shape",
                        "tiergate.validators.bad.fields.total=MONEY")
                .run(ctx -> {
                    Throwable failure = ctx.getStartupFailure();
                    assertNotNull(failure);
                    String all = messages(failure);
                    assertTrue(all.contains("tiergate.validators.bad.fields.total") || all.contains("tiergate.validators"),
                            all);
                    assertTrue(all.contains("MONEY"), all);
                });
    }

    @Test
    void missingLargePriceStopsStartup() {
        runner.withPropertyValues(
                        "tiergate.tiers.local.kind=fake", "tiergate.tiers.local.skill=1",
                        "tiergate.prices.local.input=0", "tiergate.prices.local.output=0",
                        "tiergate.validators.label.type=regex", "tiergate.validators.label.pattern=x")
                .run(ctx -> assertEquals("tiergate.prices.large",
                        rootConfigException(ctx.getStartupFailure()).property()));
    }

    private static ConfigException rootConfigException(Throwable t) {
        Throwable c = t;
        while (c != null && !(c instanceof ConfigException)) {
            c = c.getCause();
        }
        return assertInstanceOf(ConfigException.class, c, () -> "no ConfigException in " + t);
    }

    private static String messages(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            sb.append(c.getMessage()).append(" | ");
        }
        return sb.toString();
    }
}
