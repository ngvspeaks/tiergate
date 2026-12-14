package dev.tiergate.validate;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Accepts output that compiles as a single Java source file.
 *
 * <p>Compilation happens in memory: no source or class files are written to disk.
 * The code is never loaded or run, and annotation processing is off, so compiling
 * untrusted output does not execute it.
 */
public final class JavaCompileValidator implements Validator {

    private static final Pattern PUBLIC_TYPE = Pattern.compile(
            "\\bpublic\\s+(?:(?:final|abstract|sealed|non-sealed|strictfp|static)\\s+)*"
                    + "(?:class|interface|enum|record|@interface)\\s+([A-Za-z_$][A-Za-z0-9_$]*)");
    private static final Pattern ANY_TYPE = Pattern.compile(
            "\\b(?:class|interface|enum|record)\\s+[A-Za-z_$][A-Za-z0-9_$]*");
    private static final int MAX_ERRORS_REPORTED = 3;

    @Override
    public Verdict validate(String output) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            return Verdict.fail("no Java compiler available (running on a JRE?)");
        }
        String source = CodeFence.unwrap(output);
        // An empty compilation unit is legal Java; an answer with no type in it is not useful.
        if (!ANY_TYPE.matcher(source).find()) {
            return Verdict.fail("no type declaration found");
        }
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        StandardJavaFileManager std = compiler.getStandardFileManager(diagnostics, Locale.ROOT, null);
        try (var fileManager = new DiscardingFileManager(std)) {
            var unit = new SourceFromString(fileNameFor(source), source);
            List<String> options = List.of("-proc:none", "-Xlint:none", "--release", "21");
            boolean ok = compiler.getTask(null, fileManager, diagnostics, options, null, List.of(unit)).call();
            return ok ? Verdict.ok() : Verdict.fail(summarize(diagnostics));
        } catch (Exception e) {
            return Verdict.fail("compiler error: " + e.getClass().getSimpleName());
        }
    }

    /** The file must be named after its public top-level type, if it has one. */
    private static String fileNameFor(String source) {
        var m = PUBLIC_TYPE.matcher(source);
        return (m.find() ? m.group(1) : "Generated") + ".java";
    }

    private static String summarize(DiagnosticCollector<JavaFileObject> diagnostics) {
        var errors = diagnostics.getDiagnostics().stream()
                .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                .toList();
        String shown = errors.stream()
                .limit(MAX_ERRORS_REPORTED)
                .map(d -> "line %d: %s".formatted(d.getLineNumber(), d.getMessage(Locale.ROOT)))
                .collect(Collectors.joining("; "));
        return "compile failed (%d error%s): %s".formatted(errors.size(), errors.size() == 1 ? "" : "s", shown);
    }

    private static final class SourceFromString extends SimpleJavaFileObject {
        private final String source;

        SourceFromString(String fileName, String source) {
            super(URI.create("string:///" + fileName), Kind.SOURCE);
            this.source = source;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return source;
        }
    }

    /** Sends class output to memory and drops it. */
    private static final class DiscardingFileManager extends ForwardingJavaFileManager<JavaFileManager> {
        DiscardingFileManager(JavaFileManager delegate) {
            super(delegate);
        }

        @Override
        public JavaFileObject getJavaFileForOutput(Location location, String className,
                                                   JavaFileObject.Kind kind, FileObject sibling) {
            return new SimpleJavaFileObject(URI.create("mem:///" + className.replace('.', '/') + kind.extension), kind) {
                @Override
                public OutputStream openOutputStream() {
                    return new ByteArrayOutputStream();
                }
            };
        }
    }
}
