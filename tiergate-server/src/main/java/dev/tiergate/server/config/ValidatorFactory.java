package dev.tiergate.server.config;

import dev.tiergate.server.config.TiergateProperties.ValidatorProperties;
import dev.tiergate.validate.CompositeValidator;
import dev.tiergate.validate.JavaCompileValidator;
import dev.tiergate.validate.JsonShapeValidator;
import dev.tiergate.validate.RegexValidator;
import dev.tiergate.validate.SecretScanValidator;
import dev.tiergate.validate.Validator;
import dev.tiergate.validate.ValidatorRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedSet;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Builds a {@link ValidatorRegistry} from {@code tiergate.validators.*}. No Spring types used. */
public final class ValidatorFactory {

    private static final String PREFIX = "tiergate.validators.";

    private final Map<String, ValidatorProperties> specs;
    private final Map<String, Validator> built = new HashMap<>();

    private ValidatorFactory(Map<String, ValidatorProperties> specs) {
        this.specs = specs;
    }

    /** @throws ConfigException naming the first bad property */
    public static ValidatorRegistry build(Map<String, ValidatorProperties> specs) {
        if (specs.isEmpty()) {
            throw new ConfigException("tiergate.validators", "at least one validator is required");
        }
        var factory = new ValidatorFactory(specs);
        var registry = ValidatorRegistry.builder();
        for (String id : specs.keySet()) {
            registry.register(id, factory.resolve(id, new LinkedHashSet<>()));
        }
        return registry.build();
    }

    private Validator resolve(String id, SequencedSet<String> path) {
        Validator done = built.get(id);
        if (done != null) {
            return done;
        }
        if (!path.add(id)) {
            throw new ConfigException(PREFIX + path.getFirst() + ".of",
                    "all-of references form a cycle: " + String.join(" -> ", path) + " -> " + id);
        }
        Validator v = create(id, specs.get(id), path);
        path.remove(id);
        built.put(id, v);
        return v;
    }

    private Validator create(String id, ValidatorProperties spec, SequencedSet<String> path) {
        String at = PREFIX + id;
        if (spec.type() == null) {
            throw new ConfigException(at + ".type",
                    "is required (json-shape, regex, secret-scan, java-compile or all-of)");
        }
        return switch (spec.type()) {
            case JSON_SHAPE -> {
                if (spec.fields() == null || spec.fields().isEmpty()) {
                    throw new ConfigException(at + ".fields", "json-shape needs at least one field");
                }
                var b = JsonShapeValidator.builder();
                spec.fields().forEach(b::require);
                yield b.build();
            }
            case REGEX -> {
                if (spec.pattern() == null || spec.pattern().isEmpty()) {
                    throw new ConfigException(at + ".pattern", "regex needs a pattern");
                }
                try {
                    Pattern.compile(spec.pattern());
                } catch (PatternSyntaxException e) {
                    throw new ConfigException(at + ".pattern", "invalid regular expression: " + e.getDescription());
                }
                yield switch (spec.mode()) {
                    case MATCHES -> RegexValidator.matches(spec.pattern());
                    case CONTAINS -> RegexValidator.contains(spec.pattern());
                };
            }
            case SECRET_SCAN -> new SecretScanValidator();
            case JAVA_COMPILE -> new JavaCompileValidator();
            case ALL_OF -> {
                if (spec.of() == null || spec.of().isEmpty()) {
                    throw new ConfigException(at + ".of", "all-of needs at least one validator id");
                }
                List<Validator> parts = new ArrayList<>();
                for (String ref : spec.of()) {
                    if (!specs.containsKey(ref)) {
                        throw new ConfigException(at + ".of", "unknown validator id '" + ref + "'");
                    }
                    parts.add(resolve(ref, path));
                }
                yield CompositeValidator.allOf(parts.toArray(Validator[]::new));
            }
        };
    }
}
