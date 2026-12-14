package dev.tiergate.router;

import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelCallException;
import dev.tiergate.model.ModelClient;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Test client that plays back a script of behaviours, repeating the last one. */
final class ScriptedClient implements ModelClient {

    /** One scripted behaviour. Non-generic so varargs of it are reifiable. */
    @FunctionalInterface
    interface Step {
        Completion run();
    }

    private final Deque<Step> script;
    private Step last;
    private final AtomicInteger calls = new AtomicInteger();

    private ScriptedClient(List<Step> steps) {
        this.script = new ArrayDeque<>(steps);
    }

    static ScriptedClient of(Step... steps) {
        return new ScriptedClient(List.of(steps));
    }

    static ScriptedClient answering(String text) {
        return of(answer(text));
    }

    static Step answer(String text) {
        return () -> new Completion(text, 100, 20);
    }

    static Step error(String safeMessage) {
        return () -> {
            throw new ModelCallException(safeMessage);
        };
    }

    static Step hang() {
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
        return last.run();
    }

    int calls() {
        return calls.get();
    }
}
