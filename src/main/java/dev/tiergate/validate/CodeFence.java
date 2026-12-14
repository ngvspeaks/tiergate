package dev.tiergate.validate;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes one Markdown code fence that wraps the entire output, e.g. {@code ```json ... ```}.
 * Text outside the fence means the output is returned unchanged, so prose around the answer
 * still fails strict validators.
 */
final class CodeFence {

    private static final Pattern WHOLE_FENCE =
            Pattern.compile("\\A\\s*```[A-Za-z0-9_+-]*[ \\t]*\\R(.*?)\\R?```\\s*\\z", Pattern.DOTALL);

    private CodeFence() {
    }

    static String unwrap(String output) {
        Matcher m = WHOLE_FENCE.matcher(output);
        return m.matches() ? m.group(1) : output;
    }
}
