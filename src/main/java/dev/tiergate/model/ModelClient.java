package dev.tiergate.model;

/**
 * A model endpoint. Implementations may be local, hosted, or fake.
 * Implementations must not log the prompt.
 */
@FunctionalInterface
public interface ModelClient {

    /**
     * Sends the prompt and returns the model's answer.
     *
     * @throws RuntimeException if the call fails; the router records it as a failed attempt
     */
    Completion complete(String prompt);
}
