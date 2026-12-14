package dev.tiergate.model;

import java.util.Objects;

/**
 * A model's answer plus the token counts used for costing.
 *
 * @param text         the generated text
 * @param inputTokens  prompt tokens billed
 * @param outputTokens completion tokens billed
 */
public record Completion(String text, int inputTokens, int outputTokens) {

    public Completion {
        Objects.requireNonNull(text, "text");
        if (inputTokens < 0 || outputTokens < 0) {
            throw new IllegalArgumentException("token counts must be non-negative");
        }
    }
}
