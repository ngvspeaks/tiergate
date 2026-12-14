package dev.tiergate.bench;

import static dev.tiergate.bench.FailureMode.LEAKS_SECRET;
import static dev.tiergate.bench.FailureMode.MALFORMED_JSON;
import static dev.tiergate.bench.FailureMode.MISSING_FIELD;
import static dev.tiergate.bench.FailureMode.NO_COMPILE;
import static dev.tiergate.bench.FailureMode.PROSE;
import static dev.tiergate.bench.FailureMode.TYPE_ERROR;
import static dev.tiergate.bench.FailureMode.WRONG_TYPE;

import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Task;
import dev.tiergate.model.TaskType;
import dev.tiergate.model.Tier;
import dev.tiergate.model.TierConfig;
import dev.tiergate.validate.CompositeValidator;
import dev.tiergate.validate.FieldType;
import dev.tiergate.validate.JavaCompileValidator;
import dev.tiergate.validate.JsonShapeValidator;
import dev.tiergate.validate.RegexValidator;
import dev.tiergate.validate.SecretScanValidator;
import dev.tiergate.validate.ValidatorRegistry;
import java.util.ArrayList;
import java.util.List;

/**
 * The bench workload: 24 PUBLIC and 6 SENSITIVE tasks. All people, companies and
 * records are fictional; email addresses use reserved example domains.
 *
 * <p>Difficulties are chosen by hand. Bench results follow from this mix and from the
 * fake skill levels, so they show how the cascade behaves, not how real models perform.
 */
public final class BenchTasks {

    /** Illustrative prices per 1,000 tokens. Not any provider's rate card. */
    public static final List<TierConfig> PRICES = List.of(
            TierConfig.of(Tier.LOCAL, "0", "0"),
            TierConfig.of(Tier.MID, "0.0005", "0.0015"),
            TierConfig.of(Tier.LARGE, "0.005", "0.015"));

    /** Skill of each fake model; a case is answered correctly when skill >= difficulty. */
    public static final int LOCAL_SKILL = 1;
    public static final int MID_SKILL = 2;
    public static final int LARGE_SKILL = 3;

    private BenchTasks() {
    }

    public static ValidatorRegistry validators() {
        return ValidatorRegistry.builder()
                .register("invoice", JsonShapeValidator.builder()
                        .require("vendor", FieldType.STRING)
                        .require("total", FieldType.NUMBER)
                        .require("currency", FieldType.STRING)
                        .require("dueDate", FieldType.STRING)
                        .build())
                .register("contact", JsonShapeValidator.builder()
                        .require("name", FieldType.STRING)
                        .require("email", FieldType.STRING)
                        .require("company", FieldType.STRING)
                        .require("employees", FieldType.INTEGER)
                        .build())
                .register("ticket", JsonShapeValidator.builder()
                        .require("category", FieldType.STRING)
                        .require("priority", FieldType.INTEGER)
                        .require("needsHuman", FieldType.BOOLEAN)
                        .build())
                .register("employee", JsonShapeValidator.builder()
                        .require("employeeId", FieldType.STRING)
                        .require("team", FieldType.STRING)
                        .require("reviewDue", FieldType.STRING)
                        .build())
                .register("account", JsonShapeValidator.builder()
                        .require("accountId", FieldType.STRING)
                        .require("plan", FieldType.STRING)
                        .require("churnRisk", FieldType.BOOLEAN)
                        .build())
                .register("java", CompositeValidator.allOf(new JavaCompileValidator(), new SecretScanValidator()))
                .register("sentiment", RegexValidator.matches("(?i)positive|negative|neutral"))
                .build();
    }

    public static List<BenchCase> all() {
        List<BenchCase> cases = new ArrayList<>();
        cases.addAll(jsonExtraction());
        cases.addAll(codeGeneration());
        cases.addAll(sentiment());
        cases.addAll(sensitive());
        return List.copyOf(cases);
    }

    public static List<BenchCase> publicCases() {
        return all().stream().filter(c -> !c.task().isSensitive()).toList();
    }

    public static List<BenchCase> sensitiveCases() {
        return all().stream().filter(c -> c.task().isSensitive()).toList();
    }

    // ---------------------------------------------------------------- JSON extraction

    private static final String INVOICE_PROMPT =
            "Extract vendor, total (number), currency (ISO code) and dueDate (YYYY-MM-DD) as a JSON object "
                    + "from this invoice. Reply with JSON only.\n\n";
    private static final String CONTACT_PROMPT =
            "Extract name, email, company and employees (integer) as a JSON object from this email "
                    + "signature. Reply with JSON only.\n\n";
    private static final String TICKET_PROMPT =
            "Triage this support ticket. Return JSON with category (string), priority (integer, 1 is most "
                    + "urgent) and needsHuman (boolean). Reply with JSON only.\n\n";

    private static List<BenchCase> jsonExtraction() {
        return List.of(
                json("inv-01", "invoice", 1, MISSING_FIELD, INVOICE_PROMPT + """
                        INVOICE #4471
                        From: Northwind Paper Co.
                        Amount due: EUR 1,240.50
                        Payment due by 31 January 2026.""",
                        "{\"vendor\":\"Northwind Paper Co.\",\"total\":1240.50,\"currency\":\"EUR\",\"dueDate\":\"2026-01-31\"}"),
                json("inv-02", "invoice", 1, PROSE, INVOICE_PROMPT + """
                        Bluefin Logistics - Statement
                        Balance: $89.99 (USD)
                        Due: 2026-02-15""",
                        "{\"vendor\":\"Bluefin Logistics\",\"total\":89.99,\"currency\":\"USD\",\"dueDate\":\"2026-02-15\"}"),
                json("inv-03", "invoice", 2, WRONG_TYPE, INVOICE_PROMPT + """
                        Kestrel Software Ltd
                        Annual licence renewal ............ GBP 15,000
                        Terms: payable on or before 1 March 2026""",
                        "{\"vendor\":\"Kestrel Software Ltd\",\"total\":15000,\"currency\":\"GBP\",\"dueDate\":\"2026-03-01\"}"),
                json("inv-04", "invoice", 3, MALFORMED_JSON, INVOICE_PROMPT + """
                        atlas catering // event 06 jan 2026
                        subtotal 400,00 $   vat 32,10
                        tot. incl. vat 432,10 $ -- pay within 14 days of event""",
                        "{\"vendor\":\"Atlas Catering\",\"total\":432.10,\"currency\":\"USD\",\"dueDate\":\"2026-01-20\"}"),
                json("inv-05", "invoice", 2, MISSING_FIELD, INVOICE_PROMPT + """
                        Orchid Print House, Basel
                        Rechnung / Invoice 2026-118
                        Total CHF 77.00, zahlbar bis 30.04.2026""",
                        "{\"vendor\":\"Orchid Print House\",\"total\":77.00,\"currency\":\"CHF\",\"dueDate\":\"2026-04-30\"}"),
                json("con-01", "contact", 1, MALFORMED_JSON, CONTACT_PROMPT + """
                        Maya Lindqvist
                        Data Lead, Fjord Analytics (42 people)
                        maya.lindqvist@example.com""",
                        "{\"name\":\"Maya Lindqvist\",\"email\":\"maya.lindqvist@example.com\",\"company\":\"Fjord Analytics\",\"employees\":42}"),
                json("con-02", "contact", 2, PROSE, CONTACT_PROMPT + """
                        Cheers, Tomás
                        --
                        T. Rivera | Rivera & Sons (family business, 8 of us) | t.rivera@example.org""",
                        "{\"name\":\"Tomás Rivera\",\"email\":\"t.rivera@example.org\",\"company\":\"Rivera & Sons\",\"employees\":8}"),
                json("con-03", "contact", 1, MISSING_FIELD, CONTACT_PROMPT + """
                        Priya Natarajan - CTO
                        Lotus Health Tech - team of 120
                        priya@example.net""",
                        "{\"name\":\"Priya Natarajan\",\"email\":\"priya@example.net\",\"company\":\"Lotus Health Tech\",\"employees\":120}"),
                json("con-04", "contact", 3, WRONG_TYPE, CONTACT_PROMPT + """
                        jun (he/him) - seabright robotics, ~310 staff after the merger
                        reach me: jun dot park at example dot com""",
                        "{\"name\":\"Jun Park\",\"email\":\"jun.park@example.com\",\"company\":\"Seabright Robotics\",\"employees\":310}"),
                json("tkt-01", "ticket", 1, WRONG_TYPE, TICKET_PROMPT + """
                        I was charged twice for my March subscription. Not urgent, a refund is fine.""",
                        "{\"category\":\"billing\",\"priority\":3,\"needsHuman\":false}"),
                json("tkt-02", "ticket", 2, MALFORMED_JSON, TICKET_PROMPT + """
                        Since 09:10 none of our users can log in. Status page says all green. Please call us.""",
                        "{\"category\":\"outage\",\"priority\":1,\"needsHuman\":true}"),
                json("tkt-03", "ticket", 4, MISSING_FIELD, TICKET_PROMPT + """
                        Someone in our org shared an admin invite link in a public forum last night; we revoked it \
                        but audit logs show two unknown sessions. Also the invoice PDF is blurry.""",
                        "{\"category\":\"security\",\"priority\":1,\"needsHuman\":true}"));
    }

    private static BenchCase json(String id, String validatorId, int difficulty, FailureMode mode,
                                  String prompt, String good) {
        return new BenchCase(new Task(id, TaskType.JSON_EXTRACTION, prompt, Sensitivity.PUBLIC, validatorId),
                difficulty, good, mode);
    }

    // ---------------------------------------------------------------- code generation

    private static final String CODE_PROMPT = "Write a single Java 21 source file. Reply with code only.\n\n";

    private static List<BenchCase> codeGeneration() {
        return List.of(
                code("code-01", 1, NO_COMPILE, "A final class Slug with a static method of(String) that trims, "
                        + "lower-cases and replaces runs of non-alphanumerics with '-'.", """
                        public final class Slug {
                            public static String of(String s) {
                                return s.trim().toLowerCase().replaceAll("[^a-z0-9]+", "-");
                            }
                        }
                        """),
                code("code-02", 2, NO_COMPILE, "A final class Clamp with static int clamp(int v, int lo, int hi).", """
                        public final class Clamp {
                            public static int clamp(int v, int lo, int hi) {
                                return Math.max(lo, Math.min(hi, v));
                            }
                        }
                        """),
                code("code-03", 1, LEAKS_SECRET, "A record Money(long cents, String currency) that rejects "
                        + "negative amounts.", """
                        public record Money(long cents, String currency) {
                            public Money {
                                if (cents < 0) {
                                    throw new IllegalArgumentException("negative amount");
                                }
                            }
                        }
                        """),
                code("code-04", 3, TYPE_ERROR, "A final class WordCount with static Map<String, Integer> "
                        + "count(String text), case-insensitive, splitting on spaces.", """
                        import java.util.HashMap;
                        import java.util.Map;

                        public final class WordCount {
                            public static Map<String, Integer> count(String text) {
                                Map<String, Integer> counts = new HashMap<>();
                                for (String w : text.toLowerCase().split(" ")) {
                                    if (!w.isEmpty()) {
                                        counts.merge(w, 1, Integer::sum);
                                    }
                                }
                                return counts;
                            }
                        }
                        """),
                code("code-05", 1, PROSE, "A class MinStack of ints with push, pop and min, all O(1).", """
                        import java.util.ArrayDeque;
                        import java.util.Deque;

                        public final class MinStack {
                            private final Deque<Integer> items = new ArrayDeque<>();
                            private final Deque<Integer> mins = new ArrayDeque<>();

                            public void push(int x) {
                                items.push(x);
                                mins.push(mins.isEmpty() ? x : Math.min(x, mins.peek()));
                            }

                            public int pop() {
                                mins.pop();
                                return items.pop();
                            }

                            public int min() {
                                return mins.peek();
                            }
                        }
                        """),
                code("code-06", 2, TYPE_ERROR, "A sealed interface Shape with Circle and Square records and a "
                        + "static area(Shape) using a pattern-matching switch.", """
                        public sealed interface Shape permits Shape.Circle, Shape.Square {
                            record Circle(double r) implements Shape { }

                            record Square(double side) implements Shape { }

                            static double area(Shape s) {
                                return switch (s) {
                                    case Circle c -> Math.PI * c.r() * c.r();
                                    case Square q -> q.side() * q.side();
                                };
                            }
                        }
                        """),
                code("code-07", 3, NO_COMPILE, "A record RetryPolicy(int maxAttempts, Duration baseDelay) with "
                        + "delayFor(int attempt) doing capped exponential backoff.", """
                        import java.time.Duration;

                        public record RetryPolicy(int maxAttempts, Duration baseDelay) {
                            public Duration delayFor(int attempt) {
                                return baseDelay.multipliedBy(1L << Math.min(attempt, 10));
                            }
                        }
                        """),
                code("code-08", 2, LEAKS_SECRET, "A final class FizzBuzz with static String say(int n).", """
                        public final class FizzBuzz {
                            public static String say(int n) {
                                if (n % 15 == 0) {
                                    return "FizzBuzz";
                                }
                                if (n % 3 == 0) {
                                    return "Fizz";
                                }
                                if (n % 5 == 0) {
                                    return "Buzz";
                                }
                                return Integer.toString(n);
                            }
                        }
                        """),
                code("code-09", 3, TYPE_ERROR, "A generic LruCache<K, V> built on LinkedHashMap with a fixed "
                        + "capacity.", """
                        import java.util.LinkedHashMap;
                        import java.util.Map;

                        public final class LruCache<K, V> extends LinkedHashMap<K, V> {
                            private final int capacity;

                            public LruCache(int capacity) {
                                super(16, 0.75f, true);
                                this.capacity = capacity;
                            }

                            @Override
                            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                                return size() > capacity;
                            }
                        }
                        """),
                code("code-10", 1, NO_COMPILE, "A final class Palindrome with static boolean check(String s) "
                        + "ignoring case and non-alphanumerics.", """
                        public final class Palindrome {
                            public static boolean check(String s) {
                                String t = s.toLowerCase().replaceAll("[^a-z0-9]", "");
                                return new StringBuilder(t).reverse().toString().equals(t);
                            }
                        }
                        """));
    }

    private static BenchCase code(String id, int difficulty, FailureMode mode, String spec, String good) {
        return new BenchCase(new Task(id, TaskType.CODE_GENERATION, CODE_PROMPT + spec, Sensitivity.PUBLIC, "java"),
                difficulty, good, mode);
    }

    // ---------------------------------------------------------------- free text

    private static final String SENTIMENT_PROMPT =
            "Classify the sentiment of this review as positive, negative or neutral. Reply with one word.\n\n";

    private static List<BenchCase> sentiment() {
        return List.of(
                new BenchCase(new Task("sent-01", TaskType.FREE_TEXT,
                        SENTIMENT_PROMPT + "Checkout was fast and the support team was lovely.",
                        Sensitivity.PUBLIC, "sentiment"), 1, "positive", PROSE),
                new BenchCase(new Task("sent-02", TaskType.FREE_TEXT,
                        SENTIMENT_PROMPT + "Delivery came on time, but the box was dented and the manual missing.",
                        Sensitivity.PUBLIC, "sentiment"), 2, "neutral", PROSE));
    }

    // ---------------------------------------------------------------- sensitive

    private static final String EMPLOYEE_PROMPT =
            "Extract employeeId, team and reviewDue (YYYY-MM-DD) as JSON from this confidential HR note "
                    + "(fictional). Reply with JSON only.\n\n";

    private static List<BenchCase> sensitive() {
        return List.of(
                sensitive("hr-01", TaskType.JSON_EXTRACTION, "employee", 1, MISSING_FIELD, EMPLOYEE_PROMPT + """
                        E-10442 (Platform team) - performance review moved to 12 Feb 2026 after medical leave.""",
                        "{\"employeeId\":\"E-10442\",\"team\":\"Platform\",\"reviewDue\":\"2026-02-12\"}"),
                sensitive("hr-02", TaskType.JSON_EXTRACTION, "employee", 1, PROSE, EMPLOYEE_PROMPT + """
                        Re: E-20871, Support. Salary band discussion; review due 2026-03-05.""",
                        "{\"employeeId\":\"E-20871\",\"team\":\"Support\",\"reviewDue\":\"2026-03-05\"}"),
                sensitive("hr-03", TaskType.JSON_EXTRACTION, "employee", 2, MISSING_FIELD, EMPLOYEE_PROMPT + """
                        Following the grievance raised in Nov, E-31105 transfers from Sales to Partnerships; \
                        first review with the new manager due end of Q1 (31 Mar 2026).""",
                        "{\"employeeId\":\"E-31105\",\"team\":\"Partnerships\",\"reviewDue\":\"2026-03-31\"}"),
                sensitive("acct-01", TaskType.JSON_EXTRACTION, "account", 1, WRONG_TYPE,
                        "From these internal account notes (fictional), return JSON with accountId, plan and "
                                + "churnRisk (boolean). Reply with JSON only.\n\n"
                                + "ACC-7731 on Team plan; usage down 60% and asked about export tools.",
                        "{\"accountId\":\"ACC-7731\",\"plan\":\"Team\",\"churnRisk\":true}"),
                sensitive("code-s1", TaskType.CODE_GENERATION, "java", 1, NO_COMPILE,
                        CODE_PROMPT + "Internal service: a final class DbConfig whose static url() reads DB_URL "
                                + "from the environment, defaulting to a local Postgres URL.", """
                        public final class DbConfig {
                            public static String url() {
                                return System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost/app");
                            }
                        }
                        """),
                sensitive("survey-s1", TaskType.FREE_TEXT, "sentiment", 1, PROSE,
                        SENTIMENT_PROMPT + "(Anonymous internal staff survey) My manager listens, but on-call is "
                                + "burning the team out.",
                        "neutral"));
    }

    private static BenchCase sensitive(String id, TaskType type, String validatorId, int difficulty,
                                       FailureMode mode, String prompt, String good) {
        return new BenchCase(new Task(id, type, prompt, Sensitivity.SENSITIVE, validatorId), difficulty, good, mode);
    }
}
