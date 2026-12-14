package dev.tiergate.validate;

import java.util.List;

/** Passes only if every child passes. Stops at the first failure and names it. */
public final class CompositeValidator implements Validator {

    private final List<Validator> validators;

    private CompositeValidator(List<Validator> validators) {
        if (validators.isEmpty()) {
            throw new IllegalArgumentException("composite needs at least one validator");
        }
        this.validators = List.copyOf(validators);
    }

    public static CompositeValidator allOf(Validator... validators) {
        return new CompositeValidator(List.of(validators));
    }

    @Override
    public Verdict validate(String output) {
        for (Validator v : validators) {
            Verdict verdict = v.validate(output);
            if (!verdict.pass()) {
                return Verdict.fail(v.name() + ": " + verdict.reason());
            }
        }
        return Verdict.ok();
    }
}
