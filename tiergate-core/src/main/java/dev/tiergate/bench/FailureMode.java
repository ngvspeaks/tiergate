package dev.tiergate.bench;

import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How a fake model's answer goes wrong when the task is beyond its skill.
 * Each mode turns the correct answer into a realistic bad one, deterministically.
 */
public enum FailureMode {

    /** Truncated JSON: the closing brace is missing. */
    MALFORMED_JSON(good -> good.substring(0, good.lastIndexOf('}'))),

    /** The first field is dropped. */
    MISSING_FIELD(good -> replaceFirst(good, "\"\\w+\"\\s*:\\s*(?:\"[^\"]*\"|[^,}]+)\\s*,\\s*", "")),

    /** The first number or boolean value is quoted as a string. */
    WRONG_TYPE(good -> {
        Matcher m = Pattern.compile(":\\s*(-?\\d+(?:\\.\\d+)?|true|false)").matcher(good);
        if (!m.find()) {
            throw new IllegalStateException("WRONG_TYPE needs a number or boolean field");
        }
        return good.substring(0, m.start(1)) + '"' + m.group(1) + '"' + good.substring(m.end(1));
    }),

    /** The answer is wrapped in chat, so it is no longer clean JSON, Java or a label. */
    PROSE(good -> "Sure! Here is the answer:\n" + good + "\nLet me know if you need anything else."),

    /** The last semicolon is dropped. */
    NO_COMPILE(good -> {
        int i = good.lastIndexOf(';');
        if (i < 0) {
            throw new IllegalStateException("NO_COMPILE needs a semicolon");
        }
        return good.substring(0, i) + good.substring(i + 1);
    }),

    /** A field with the wrong type is added to the class body. */
    TYPE_ERROR(good -> insertBeforeLastBrace(good, "    int broken = \"not a number\";\n")),

    /** A hard-coded API key is added. Compiles fine; only the secret scan catches it. */
    LEAKS_SECRET(good -> insertBeforeLastBrace(good,
            // Built from parts so this source file does not itself look like a leaked key.
            "    static final String API_KEY = \"" + "sk" + "-" + "demo".repeat(6) + "\";\n"));

    private final UnaryOperator<String> corrupt;

    FailureMode(UnaryOperator<String> corrupt) {
        this.corrupt = corrupt;
    }

    public String apply(String goodAnswer) {
        String bad = corrupt.apply(goodAnswer);
        if (bad.equals(goodAnswer)) {
            throw new IllegalStateException(name() + " did not change the answer");
        }
        return bad;
    }

    private static String replaceFirst(String s, String regex, String replacement) {
        return Pattern.compile(regex).matcher(s).replaceFirst(replacement);
    }

    private static String insertBeforeLastBrace(String source, String line) {
        int i = source.lastIndexOf('}');
        if (i < 0) {
            throw new IllegalStateException("no closing brace");
        }
        return source.substring(0, i) + line + source.substring(i);
    }
}
