package dev.tiergate.validate;

import java.util.Objects;
import java.util.regex.Pattern;

/** Accepts output that matches a regular expression, either in full or anywhere. */
public final class RegexValidator implements Validator {

    private final Pattern pattern;
    private final boolean fullMatch;

    private RegexValidator(Pattern pattern, boolean fullMatch) {
        this.pattern = Objects.requireNonNull(pattern, "pattern");
        this.fullMatch = fullMatch;
    }

    /** The whole output (ignoring surrounding whitespace) must match. */
    public static RegexValidator matches(String regex) {
        return new RegexValidator(Pattern.compile(regex), true);
    }

    /** The pattern must occur somewhere in the output. */
    public static RegexValidator contains(String regex) {
        return new RegexValidator(Pattern.compile(regex), false);
    }

    @Override
    public Verdict validate(String output) {
        var m = pattern.matcher(fullMatch ? output.strip() : output);
        boolean ok = fullMatch ? m.matches() : m.find();
        if (ok) {
            return Verdict.ok();
        }
        return Verdict.fail((fullMatch ? "output does not match /%s/" : "output does not contain /%s/")
                .formatted(pattern.pattern()));
    }
}
