package dev.tiergate.validate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class JavaCompileValidatorTest {

    private final JavaCompileValidator compiler = new JavaCompileValidator();

    @Test
    void acceptsPublicClassNamedAfterFile() {
        String src = """
                public final class Adder {
                    public static int add(int a, int b) { return a + b; }
                }
                """;
        assertTrue(compiler.validate(src).pass());
    }

    @Test
    void acceptsRecordAndNonPublicTypes() {
        assertTrue(compiler.validate("public record Point(int x, int y) {}").pass());
        assertTrue(compiler.validate("class Helper { int twice(int x) { return 2 * x; } }").pass());
    }

    @Test
    void acceptsSourceInsideCodeFence() {
        assertTrue(compiler.validate("```java\npublic class A { }\n```").pass());
    }

    @Test
    void rejectsSyntaxErrorWithLineNumber() {
        Verdict v = compiler.validate("""
                public class Broken {
                    int f() { return 1 }
                }
                """);
        assertFalse(v.pass());
        assertTrue(v.reason().startsWith("compile failed"), v.reason());
        assertTrue(v.reason().contains("line 2"), v.reason());
    }

    @Test
    void rejectsTypeErrors() {
        Verdict v = compiler.validate("public class T { String s = 42; }");
        assertFalse(v.pass());
        assertTrue(v.reason().contains("incompatible types"), v.reason());
    }

    @Test
    void rejectsProseAndEmptyOutput() {
        assertFalse(compiler.validate("Sure! Here is the class you asked for.").pass());
        assertFalse(compiler.validate("").pass());
        assertFalse(compiler.validate("// nothing here\nimport java.util.List;").pass());
    }

    @Test
    void writesNoClassFilesToWorkingDirectory() {
        compiler.validate("public class NoDiskOutput { }");
        assertFalse(Files.exists(Path.of("NoDiskOutput.class")));
    }
}
