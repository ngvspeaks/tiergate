package dev.tiergate.bench;

import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelCallException;
import dev.tiergate.model.ModelClient;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A deterministic stand-in for a model. It knows the bench cases, and answers a case
 * correctly if and only if its skill is at least the case's difficulty. No randomness,
 * no network, no API key.
 */
public final class FakeModelClient implements ModelClient {

    private final String name;
    private final int skill;
    private final Map<String, BenchCase> byPrompt = new HashMap<>();
    private final AtomicInteger calls = new AtomicInteger();

    public FakeModelClient(String name, int skill, Collection<BenchCase> cases) {
        this.name = name;
        this.skill = skill;
        for (BenchCase c : cases) {
            if (byPrompt.put(c.task().prompt(), c) != null) {
                throw new IllegalArgumentException("duplicate prompt in bench cases: " + c.task().id());
            }
        }
    }

    @Override
    public Completion complete(String prompt) {
        calls.incrementAndGet();
        BenchCase c = byPrompt.get(prompt);
        if (c == null) {
            throw new ModelCallException(name + ": unknown prompt");
        }
        String answer = skill >= c.difficulty() ? c.goodAnswer() : c.badAnswer();
        return new Completion(answer, estimateTokens(prompt), estimateTokens(answer));
    }

    /** Roughly four characters per token, rounded up. */
    static int estimateTokens(String text) {
        return Math.max(1, (text.length() + 3) / 4);
    }

    public int calls() {
        return calls.get();
    }

    public int skill() {
        return skill;
    }

    @Override
    public String toString() {
        return "FakeModelClient[" + name + ", skill=" + skill + "]";
    }
}
