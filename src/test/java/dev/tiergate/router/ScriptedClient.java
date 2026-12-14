package dev.tiergate.router;

import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelCallException;
import dev.tiergate.model.ModelClient;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Test client that plays back a script of behaviours, repeating the last one. */
final class ScriptedClient implements ModelClient {

    private final Deque<Supplier<Completion>> script;
    private Supplier<Completion> last;
    private final AtomicInteger calls = new AtomicInteger();

    private ScriptedClient(List<Supplier<Completion>> steps) {
        this.script = new ArrayDeque<>(steps);
    }

    @SafeVarargs
    static ScriptedClient of(Supplier<Completion>... steps) {
        return new ScriptedClient(List.of(steps));
    }

    static ScriptedClient answering(String text) {
        return of(answer(text));
    }

    static Supplier<Completion> answer(String text) {
        return () -> new Completion(text, 100, 20);
    }

    static Supplier<Completion> error(String safeMessage) {
        return () -> {
            throw new ModelCallException(safeMessage);
        };
    }

    static Supplier<Completion> hang() {
        return () -> {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Completion("too late", 1, 1);
        };
    }

    @Override
    public synchronized Completion complete(String prompt) {
        calls.incrementAndGet();
        if (!script.isEmpty()) {
            last = script.poll();
        }
        return last.get();
    }

    int calls() {
        return calls.get();
    }
}
