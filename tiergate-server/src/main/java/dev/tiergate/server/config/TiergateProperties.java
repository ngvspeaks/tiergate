package dev.tiergate.server.config;

import dev.tiergate.model.Tier;
import dev.tiergate.validate.FieldType;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Everything under {@code tiergate.*}. Bound once at startup; turned into core objects by
 * {@link ClientFactory} and {@link ValidatorFactory}, which also check it.
 *
 * @param maxAttempts most model calls per task, across tiers and retries
 * @param tiers       client for each tier; a tier left out is skipped
 * @param prices      price per 1,000 tokens for each tier; LARGE is always required
 * @param validators  validator id to its definition
 */
@ConfigurationProperties("tiergate")
public record TiergateProperties(
        @DefaultValue("6") int maxAttempts,
        Map<Tier, TierProperties> tiers,
        Map<Tier, PriceProperties> prices,
        Map<String, ValidatorProperties> validators) {

    public TiergateProperties {
        tiers = tiers == null ? Map.of() : tiers;
        prices = prices == null ? Map.of() : prices;
        validators = validators == null ? Map.of() : validators;
    }

    public enum ClientKind {
        /** Any OpenAI-compatible chat-completions server, such as Ollama or a hosted API. */
        OPENAI,
        /** The deterministic bench fake. Answers bench prompts only; for demos and tests. */
        FAKE
    }

    /**
     * @param kind            which client to build
     * @param endpoint        chat-completions URL ({@code openai} only)
     * @param model           model name ({@code openai} only)
     * @param apiKeyEnv       name of the environment variable holding the API key; never the key
     * @param skill           skill level ({@code fake} only)
     * @param retries         extra calls on this tier after an error or timeout
     * @param timeout         request timeout for one call
     * @param connectTimeout  connect timeout ({@code openai} only)
     * @param maxOutputTokens optional {@code max_tokens}
     */
    public record TierProperties(
            @DefaultValue("openai") ClientKind kind,
            URI endpoint,
            String model,
            String apiKeyEnv,
            Integer skill,
            @DefaultValue("0") int retries,
            @DefaultValue("120s") Duration timeout,
            @DefaultValue("5s") Duration connectTimeout,
            Integer maxOutputTokens) {
    }

    /** Prices per 1,000 tokens, as decimals. */
    public record PriceProperties(BigDecimal input, BigDecimal output) {
    }

    public enum ValidatorType {
        JSON_SHAPE, REGEX, SECRET_SCAN, JAVA_COMPILE, ALL_OF
    }

    public enum RegexMode {
        /** The whole output must match. */
        MATCHES,
        /** The pattern must occur somewhere. */
        CONTAINS
    }

    /**
     * @param type    which validator
     * @param fields  required top-level fields and types ({@code json-shape})
     * @param pattern regular expression ({@code regex})
     * @param mode    full match or contains ({@code regex})
     * @param of      ids of other validators that must all pass ({@code all-of})
     */
    public record ValidatorProperties(
            ValidatorType type,
            Map<String, FieldType> fields,
            String pattern,
            @DefaultValue("matches") RegexMode mode,
            List<String> of) {
    }
}
