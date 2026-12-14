package dev.tiergate.validate;

/**
 * A deterministic check on model output. Same input, same verdict; no model calls.
 */
@FunctionalInterface
public interface Validator {

    Verdict validate(String output);

    /** Short name used in composite failure reasons. */
    default String name() {
        return getClass().getSimpleName();
    }
}
