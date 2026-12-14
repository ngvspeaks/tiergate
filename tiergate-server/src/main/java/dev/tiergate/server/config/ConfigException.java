package dev.tiergate.server.config;

/**
 * A {@code tiergate.*} setting is missing or wrong. The message starts with the property path
 * and never contains secret values.
 */
public final class ConfigException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    private final String property;

    public ConfigException(String property, String problem) {
        super(property + ": " + problem);
        this.property = property;
    }

    public String property() {
        return property;
    }
}
