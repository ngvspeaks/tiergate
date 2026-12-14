package dev.tiergate.validate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Looks up the validator named by a task's {@code validatorId}. Immutable once built. */
public final class ValidatorRegistry {

    private final Map<String, Validator> byId;

    private ValidatorRegistry(Map<String, Validator> byId) {
        this.byId = Map.copyOf(byId);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** @throws IllegalArgumentException if no validator has this id */
    public Validator get(String id) {
        Validator v = byId.get(id);
        if (v == null) {
            throw new IllegalArgumentException("unknown validator id: " + id);
        }
        return v;
    }

    public boolean contains(String id) {
        return byId.containsKey(id);
    }

    /** All registered ids, sorted. */
    public java.util.SortedSet<String> ids() {
        return java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(byId.keySet()));
    }

    public static final class Builder {
        private final Map<String, Validator> byId = new LinkedHashMap<>();

        public Builder register(String id, Validator validator) {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(validator, "validator");
            if (byId.putIfAbsent(id, validator) != null) {
                throw new IllegalArgumentException("duplicate validator id: " + id);
            }
            return this;
        }

        public ValidatorRegistry build() {
            return new ValidatorRegistry(byId);
        }
    }
}
