package dev.tiergate.model;

/** Broad category of work. Used for reporting; validation is chosen by {@link Task#validatorId()}. */
public enum TaskType {
    JSON_EXTRACTION,
    CODE_GENERATION,
    FREE_TEXT
}
