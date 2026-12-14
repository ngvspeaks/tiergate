package dev.tiergate.server.config;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/** Turns a {@link ConfigException} into Spring Boot's short "APPLICATION FAILED TO START" report. */
class ConfigFailureAnalyzer extends AbstractFailureAnalyzer<ConfigException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, ConfigException cause) {
        return new FailureAnalysis(
                "Invalid tiergate configuration: " + cause.getMessage(),
                "Fix '" + cause.property() + "' in application.yml (or the matching environment variable or "
                        + "command-line property) and restart.",
                cause);
    }
}
