# tiergate

**A cost-aware model gateway for Java 21.** tiergate sends each task to the cheapest model that
can handle it, checks every answer with deterministic validators, and escalates to a bigger
model only when the check fails. Sensitive tasks never leave your machine. Every call is
logged with its cost, so you can see what the cascade saved compared with always using the
large model.

- **Cheapest capable tier first:** LOCAL → MID → LARGE, one step at a time.
- **No LLM-as-judge:** answers are checked by a JSON shape check, a regex, a secret scan and
  `javac`. See [ADR 0001](docs/adr/0001-deterministic-validation.md).
- **Local-only for sensitive data:** a SENSITIVE task that fails on LOCAL is an error, never
  an escalation.
- **Exact cost ledger:** `BigDecimal` money, one entry per call, and a summary with savings
  against an always-LARGE baseline.
- **Small core, optional server:** `tiergate-core` is a library that depends on Jackson only
  (the build fails if Spring ever reaches it). `tiergate-server` wraps it in a Spring Boot REST
  API, configured from YAML. Works with Ollama and any OpenAI-compatible API.

### Demo (50 seconds)

[![tiergate demo: the bench, an escalation from LOCAL to LARGE, and a SENSITIVE task that stays local](docs/demo/tiergate-demo.png)](docs/demo/tiergate-demo.mp4)

[Watch the demo video](docs/demo/tiergate-demo.mp4): the bench, a task escalating from LOCAL to
LARGE over the REST API, and a SENSITIVE task that fails locally and is not escalated. All
output in it is from real runs, using the bench's deterministic fake models and illustrative
prices.

## How it works

```mermaid
flowchart TD
    start["route(task)"] --> allowed["Allowed tiers, cheapest first<br/>PUBLIC: LOCAL, MID, LARGE<br/>SENSITIVE: LOCAL only"]
    allowed --> next{"Another allowed tier,<br/>and calls left under maxAttempts?"}
    next -- no --> failed["Failed<br/>SENSITIVE_LOCAL_FAILED, ALL_TIERS_FAILED<br/>or MAX_ATTEMPTS_REACHED"]
    next -- yes --> callModel["Call the tier's model"]
    callModel --> answered{"Answer within<br/>the tier's timeout?"}
    answered -- "no: error or timeout" --> retry{"Retries left<br/>on this tier?"}
    retry -- yes --> callModel
    retry -- no --> next
    answered -- yes --> valid{"Validator passes?"}
    valid -- "no: escalate" --> next
    valid -- yes --> routed["Routed: tier + answer"]
```

- **A validation failure escalates straight away.** Calling the same model with the same
  prompt again rarely helps.
- **Call errors and timeouts retry on the same tier**, up to that tier's `maxRetries`.
- **Every attempt is recorded** in the `RoutingResult`, with the tier, try number, latency and
  reason: `Passed`, `Rejected` (with the verdict), `Errored` or `TimedOut`.
- **The `Ledger` turns those attempts into cost entries.**

### Architecture

```mermaid
flowchart LR
    subgraph machine["Your machine"]
        caller["Caller"] -->|Task| router["Router"]
        router -->|which tiers?| policy["TierPolicy"]
        router -->|check answer| validators["Validators<br/>JSON shape, regex,<br/>secret scan, javac"]
        router -->|RoutingResult| ledger[("Ledger")]
        router --> localc["LOCAL client"]
        router --> midc["MID client"]
        router --> largec["LARGE client"]
        localc -->|"HTTP, loopback only"| ollama["Ollama<br/>localhost:11434"]
    end
    midc -->|"HTTPS, PUBLIC tasks only"| midapi["Hosted mid-size model"]
    largec -->|"HTTPS, PUBLIC tasks only"| largeapi["Hosted large model"]
```

| Module | Contents | Dependencies |
|---|---|---|
| `tiergate-core` | Routing, validation, ledger, HTTP client, bench, live demo | Jackson 3 |
| `tiergate-server` | REST API and YAML configuration over the core | `tiergate-core`, Spring Boot 4.2 (Web MVC) |

See [ADR 0002](docs/adr/0002-module-split-and-jackson-3.md) for why it is split this way.

| Package (core) | Contents |
|---|---|
| `dev.tiergate.model` | `Tier`, `Task`, `Sensitivity`, `TaskType`, `Completion`, `ModelClient`, `TierConfig` (prices), `ModelCallException` |
| `dev.tiergate.validate` | `Validator`, `Verdict`, `JsonShapeValidator`, `RegexValidator`, `SecretScanValidator`, `JavaCompileValidator`, `CompositeValidator`, `ValidatorRegistry` |
| `dev.tiergate.router` | `TierPolicy`, `Router`, `RouterConfig`, `TierSettings` (retries, timeout), `Attempt`, `RoutingResult` |
| `dev.tiergate.ledger` | `Ledger`, `LedgerEntry`, `LedgerSummary` |
| `dev.tiergate.client` | `OpenAiCompatibleClient`, `ClientConfig` |
| `dev.tiergate.bench` | Deterministic fake models, 30 bench tasks, `Bench` main |
| `dev.tiergate.demo` | `LiveDemo` main: bench tasks against Ollama or a hosted API |

| Package (server) | Contents |
|---|---|
| `dev.tiergate.server.config` | `TiergateProperties` (binds `tiergate.*`), factories for clients, validators and the ledger, startup error messages |
| `dev.tiergate.server.api` | `POST /v1/tasks`, `GET /v1/ledger/*`, `GET /v1/validators`, request checks and error responses |

## Quick start

Requires a **JDK 21** (not a JRE: `JavaCompileValidator` needs `javax.tools`) and Maven 3.9+.

```bash
mvn test
```

```bash
mvn -q -pl tiergate-core compile exec:java
```

```bash
mvn -q -pl tiergate-core compile exec:java -Dexec.args=--per-task
```

The bench uses fake models only. It needs no API key and makes no network calls.

## Bench results

Output of `mvn -q -pl tiergate-core compile exec:java`, copied verbatim:

```
tiergate bench: deterministic fake models, illustrative prices (not a real rate card)

Workload: 24 PUBLIC tasks (difficulty 1: 10, difficulty 2: 8, difficulty 3: 5, difficulty 4: 1) + 6 SENSITIVE tasks
Fake skill: LOCAL 1, MID 2, LARGE 3. A fake answers correctly iff skill >= difficulty.
Prices per 1k tokens (in/out): LOCAL 0/0, MID 0.0005/0.0015, LARGE 0.005/0.015

PUBLIC tasks
mode           passed pass rate  calls  LOCAL   MID  LARGE        cost  vs always-LARGE
cascade         23/24     95.8%     44     24    14      6   $0.007383   63.00% cheaper
always-LARGE    23/24     95.8%     24      0     0     24   $0.019955         baseline
always-LOCAL    10/24     41.7%     24     24     0      0   $0.000000  100.00% cheaper

Ledger estimate of LARGE-only cost from the cascade's own tokens: $0.019955 (savings 63.00%)

SENSITIVE tasks (LOCAL only, in every mode)
passed 5/6, failed on LOCAL and not escalated: 1 [hr-03], calls to hosted tiers: 0
```

With `--per-task`, every attempt shows why it escalated (excerpt):

```
  inv-04    d3 -> LARGE
      LOCAL#1 validation failed: invalid JSON at line 1, column 82
      MID#1 validation failed: invalid JSON at line 1, column 82
      LARGE#1 ok
  code-08   d2 -> MID
      LOCAL#1 validation failed: SecretScanValidator: possible secret: sk- style API key
      MID#1 ok
  tkt-03    d4 -> FAILED ALL_TIERS_FAILED
      LOCAL#1 validation failed: missing field 'category'
      MID#1 validation failed: missing field 'category'
      LARGE#1 validation failed: missing field 'category'
  hr-03     d2 -> FAILED SENSITIVE_LOCAL_FAILED
      LOCAL#1 validation failed: missing field 'employeeId'
```

### How to read these numbers

**The bench shows how the mechanism works. It is not a measurement of real models.** The
figures follow directly from assumptions I chose, and the bench prints them:

- **Workload:** the difficulty of each task was set by hand. With more hard tasks, the cascade
  escalates more and saves less. It can even cost more than always-LARGE, and the ledger reports
  that as negative savings.
- **Fake models:** each fake answers correctly if and only if its skill is at least the task's
  difficulty. Wrong answers are realistic failures: broken JSON, a missing field, a wrong type,
  chat around the answer, code that doesn't compile, a leaked key. Real models are not this
  tidy.
- **Prices:** illustrative, with LARGE at 10× MID per token, not any provider's rate card.
  LOCAL is priced at 0 per token. Hardware and electricity are not modelled.
- **Tokens:** estimated as characters ÷ 4.

What the bench *does* show:

- At the same pass rate as always-LARGE, the cascade sent 6 of its 44 calls to LARGE.
- It made more calls in total (44 vs 24), so it will be **slower**, even though it's cheaper.
- Every escalation has a concrete, logged reason.
- Sensitive tasks never reach a hosted tier: 0 hosted calls, checked at runtime. The bench
  exits with status 1 if that ever changes.

The *ledger estimate* line prices the cascade's own final answers at LARGE rates. Here it
exactly matches the measured always-LARGE cost, because the fakes return identical text on
every tier. With real models the two would differ, which is why the bench reports both.

## Try it against real models (Ollama)

`LiveDemo` runs bench tasks against real models. It defaults to 8 tasks covering every task
type, plus 2 SENSITIVE ones. LOCAL runs on Ollama. MID and LARGE can be bigger Ollama
models, so the whole cascade runs on your machine without an API key, or they can point at a
hosted API.

```bash
ollama pull llama3.2:1b && ollama pull llama3.2:3b && ollama pull qwen2.5-coder:7b
```

```bash
mvn -q -pl tiergate-core compile exec:java -Dexec.mainClass=dev.tiergate.demo.LiveDemo \
  -Dexec.args="--local=llama3.2:1b --mid=llama3.2:3b --large=qwen2.5-coder:7b"
```

To put LARGE on a hosted OpenAI-compatible API instead, with the key read from an environment
variable:

```bash
mvn -q -pl tiergate-core compile exec:java -Dexec.mainClass=dev.tiergate.demo.LiveDemo \
  -Dexec.args="--local=llama3.2:1b --mid=llama3.2:3b --large=MODEL --large-endpoint=https://HOST/v1/chat/completions --large-key-env=MY_API_KEY"
```

Options:

- `--tasks=all` runs all 30 tasks; `--tasks=inv-01,code-07` picks specific ones.
- `--show-answers` prints accepted answers. Prompts are never printed.
- `--help` lists everything.

What the demo checks for you:

- **Preflight:** if Ollama isn't running, it says so and exits. If a model isn't pulled, it
  prints the `ollama pull` command.
- **LOCAL must be local:** it refuses a non-loopback endpoint for LOCAL, plain `http://` to a
  remote host, and a key variable that isn't set.
- **Exit codes:** 0 on success, 2 for bad options, 3 if the server is unreachable, and 1 if a
  SENSITIVE task ever reaches MID or LARGE.

Notes:

- **SENSITIVE tasks stay on the LOCAL tier even when MID and LARGE are local models.** The policy
  works on tiers, not on where a model happens to run.
- **Costs use the bench's illustrative prices.** They show the mechanism, not a bill.
- **Results with real models will vary**, unlike the deterministic bench above. These model names
  are suggestions; any chat model works.
- **Tested against a stub only.** `LiveDemoTest` runs the demo end to end against a local stub
  that speaks Ollama's API. It hasn't been run against a real Ollama in this repository, so
  there's no sample output here.

## Using it

```java
var validators = ValidatorRegistry.builder()
        .register("invoice", JsonShapeValidator.builder()
                .require("vendor", FieldType.STRING)
                .require("total", FieldType.NUMBER)
                .build())
        .register("java", CompositeValidator.allOf(new JavaCompileValidator(), new SecretScanValidator()))
        .build();

URI hosted = URI.create("https://api.example.com/v1/chat/completions");
var config = RouterConfig.builder()
        .tier(Tier.LOCAL, new OpenAiCompatibleClient(ClientConfig.ollama("llama3.2")),
                TierSettings.of(1, Duration.ofSeconds(60)))       // 1 retry on error/timeout
        .tier(Tier.MID, new OpenAiCompatibleClient(ClientConfig.hosted(hosted, "mid-model", "TIERGATE_MID_KEY")))
        .tier(Tier.LARGE, new OpenAiCompatibleClient(ClientConfig.hosted(hosted, "large-model", "TIERGATE_LARGE_KEY")))
        .maxAttempts(5)
        .build();

// Your provider's prices per 1,000 tokens, as decimal strings.
var ledger = new Ledger(List.of(
        TierConfig.of(Tier.LOCAL, "0", "0"),
        TierConfig.of(Tier.MID, MID_IN, MID_OUT),
        TierConfig.of(Tier.LARGE, LARGE_IN, LARGE_OUT)));

try (var router = new Router(config, validators)) {
    var task = new Task("inv-1", TaskType.JSON_EXTRACTION, prompt, Sensitivity.PUBLIC, "invoice");
    RoutingResult result = router.route(task);
    ledger.record(result);
    switch (result) {
        case RoutingResult.Routed r -> use(r.completion().text());
        case RoutingResult.Failed f -> System.err.println(f.describe()); // safe to log: no prompt text
    }
}
System.out.println(ledger.summary());
```

- **API keys:** `TIERGATE_MID_KEY` and `TIERGATE_LARGE_KEY` are the *names* of environment
  variables. A key is read from the environment when the client is built; it never appears in
  code or config.
- **Endpoints and models:** `api.example.com` and the model names are placeholders. Use any
  OpenAI-compatible chat-completions endpoint.
- **Checked:** this snippet compiles against the current code. It hasn't been run against a
  live model in this repository.

## Run it as a service

`tiergate-server` exposes the router over HTTP. Build it, then start it with the `fake`
profile, which uses the bench's fake models on all three tiers and needs nothing else:

```bash
mvn -q install -DskipTests
```

```bash
java -jar tiergate-server/target/tiergate-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=fake
```

It logs where each tier goes, and listens on `127.0.0.1:8080` only:

```
tier LOCAL: bench fake, skill 1 (stays on this machine)
tier MID: bench fake, skill 2 (PUBLIC tasks only)
tier LARGE: bench fake, skill 3 (PUBLIC tasks only)
```

Without a profile it uses the shipped `application.yml`: LOCAL only, on Ollama's `llama3.2`.
Any setting can be overridden on the command line, for example
`--tiergate.tiers.local.model=llama3.2:1b`.

### Endpoints

| Method and path | Returns |
|---|---|
| `POST /v1/tasks` | **200** with the tier and the answer, or **422** with the failure reason. Both list every attempt with its tokens, cost and latency |
| `GET /v1/ledger/summary` | Totals, calls per tier, the always-LARGE estimate and savings |
| `GET /v1/ledger/entries?limit=N` | The last N calls (default 100, at most 1,000). Metadata only |
| `GET /v1/validators` | The configured validator ids |

A task is `{"id", "type", "sensitivity", "validatorId", "prompt"}`. `sensitivity`
(`PUBLIC` or `SENSITIVE`), `validatorId` and `prompt` are required. `id` is optional (a UUID
is generated) and must match `[A-Za-z0-9._:-]{1,64}`. `type` defaults to `FREE_TEXT`. Prompts
can be up to 200,000 characters. Money is returned as an exact decimal string.

### Examples

The request bodies are in [`tiergate-server/examples/`](tiergate-server/examples). They are
bench tasks, so the fake models recognise them; `ExamplesTest` keeps them identical to the
bench. The output below is from a real run against a freshly started server, formatted
with `jq`, from the repository root.

**Answered on LOCAL** (HTTP 200):

```
$ curl -s -H 'Content-Type: application/json' -d @tiergate-server/examples/sent-01.json localhost:8080/v1/tasks | jq
{
  "taskId": "sent-01",
  "status": "ROUTED",
  "tier": "LOCAL",
  "answer": "positive",
  "cost": "0",
  "attempts": [
    {
      "tier": "LOCAL",
      "tryNumber": 1,
      "outcome": "PASSED",
      "reason": "ok",
      "inputTokens": 36,
      "outputTokens": 2,
      "cost": "0",
      "latencyMs": 2
    }
  ]
}
```

**Escalated twice, answered on LARGE** (HTTP 200):

```
$ curl -s -H 'Content-Type: application/json' -d @tiergate-server/examples/inv-04.json localhost:8080/v1/tasks | jq
{
  "taskId": "inv-04",
  "status": "ROUTED",
  "tier": "LARGE",
  "answer": "{\"vendor\":\"Atlas Catering\",\"total\":432.10,\"currency\":\"USD\",\"dueDate\":\"2026-01-20\"}",
  "cost": "0.0006985",
  "attempts": [
    {
      "tier": "LOCAL",
      "tryNumber": 1,
      "outcome": "REJECTED",
      "reason": "validation failed: invalid JSON at line 1, column 82",
      "inputTokens": 64,
      "outputTokens": 21,
      "cost": "0",
      "latencyMs": 0
    },
    {
      "tier": "MID",
      "tryNumber": 1,
      "outcome": "REJECTED",
      "reason": "validation failed: invalid JSON at line 1, column 82",
      "inputTokens": 64,
      "outputTokens": 21,
      "cost": "0.0000635",
      "latencyMs": 0
    },
    {
      "tier": "LARGE",
      "tryNumber": 1,
      "outcome": "PASSED",
      "reason": "ok",
      "inputTokens": 64,
      "outputTokens": 21,
      "cost": "0.000635",
      "latencyMs": 0
    }
  ]
}
```

**SENSITIVE, failed on LOCAL and not escalated** (HTTP 422):

```
$ curl -s -H 'Content-Type: application/json' -d @tiergate-server/examples/hr-03.json localhost:8080/v1/tasks | jq
{
  "taskId": "hr-03",
  "status": "FAILED",
  "failureReason": "SENSITIVE_LOCAL_FAILED",
  "cost": "0",
  "attempts": [
    {
      "tier": "LOCAL",
      "tryNumber": 1,
      "outcome": "REJECTED",
      "reason": "validation failed: missing field 'employeeId'",
      "inputTokens": 69,
      "outputTokens": 12,
      "cost": "0",
      "latencyMs": 0
    }
  ]
}
```

**Invalid requests** (HTTP 400) name the field and the rule, never the value sent:

```
$ curl -s -H 'Content-Type: application/json' -d '{"id": "a b", "prompt": "hi", "sensitivity": "PUBLIC", "validatorId": "nope"}' localhost:8080/v1/tasks | jq
{
  "detail": "The request has invalid fields.",
  "status": 400,
  "title": "Bad Request",
  "errors": [
    {
      "field": "id",
      "message": "must match [A-Za-z0-9._:-]{1,64}"
    },
    {
      "field": "validatorId",
      "message": "is not a configured validator; see GET /v1/validators"
    }
  ]
}
```

A body that can't be read as a task, such as an unknown enum value, gets the same shape
with that one error; the other checks run only once the body parses.

**The ledger after those three tasks:**

```
$ curl -s localhost:8080/v1/ledger/summary | jq
{
  "tasks": 3,
  "tasksPassed": 2,
  "passRate": 0.6666666666666666,
  "calls": 5,
  "callsByTier": {
    "LOCAL": 3,
    "MID": 1,
    "LARGE": 1
  },
  "totalCost": "0.0006985",
  "sensitiveCost": "0",
  "publicCost": "0.0006985",
  "largeOnlyEstimate": "0.000845",
  "savingsPercent": "17.34"
}
```

```
$ curl -s 'localhost:8080/v1/ledger/entries?limit=2' | jq -c '.entries[]'
{"taskId":"inv-04","sensitivity":"PUBLIC","tier":"LARGE","tryNumber":1,"outcome":"PASSED","reason":"ok","inputTokens":64,"outputTokens":21,"cost":"0.000635","latencyMs":0}
{"taskId":"hr-03","sensitivity":"SENSITIVE","tier":"LOCAL","tryNumber":1,"outcome":"REJECTED","reason":"validation failed: missing field 'employeeId'","inputTokens":69,"outputTokens":12,"cost":"0","latencyMs":0}
```

How to read these:

- **Savings depend on the mix.** `inv-04` cost $0.0006985, more than the $0.000635 its
  LARGE call alone would have cost, because the MID attempt was wasted. `sent-01` cost
  nothing instead of $0.00021 at LARGE rates. Together that is 17.34% saved: the
  always-LARGE estimate is $0.000845. Over the whole bench workload it is 63.00%. Sending all 30 bench tasks
  through the API reproduces the bench's call counts and costs; `TaskApiTest` checks this.
- **`hr-03` is in `calls` and `tasks`**, but not in the savings comparison, because SENSITIVE
  tasks could never run on LARGE.
- **Latencies are near 0** because the fakes answer instantly. Prices are the same
  illustrative ones as the bench.

### Configuration

Everything is under `tiergate:` in
[`application.yml`](tiergate-server/src/main/resources/application.yml): tiers, prices per
1,000 tokens, validators and `max-attempts`. To add a hosted MID tier:

```yaml
tiergate:
  tiers:
    mid:
      endpoint: https://api.example.com/v1/chat/completions   # https is required off-machine
      model: your-mid-model
      api-key-env: TIERGATE_MID_KEY                           # the variable's name, never the key
      retries: 1
      timeout: 60s
```

The configuration is checked at startup, and the server refuses to start if it is wrong.
For example, pointing LOCAL at a hosted API:

```
$ java -jar tiergate-server/target/tiergate-server-0.1.0-SNAPSHOT.jar --tiergate.tiers.local.endpoint=https://api.example.com/v1/chat/completions
...
Description:

Invalid tiergate configuration: tiergate.tiers.local.endpoint: tier LOCAL must stay on this machine, but its client is remote: OpenAiCompatibleClient[model=llama3.2, host=api.example.com, auth=none]

Action:

Fix 'tiergate.tiers.local.endpoint' in application.yml (or the matching environment variable or command-line property) and restart.
```

Other startup checks: a missing price for a configured tier or for LARGE, an API-key
variable that isn't set, plain `http://` to a remote host, an unknown or circular validator
reference, and a regex that doesn't compile.

## Security model

### What leaves the machine

| Data | Where it can go | How that is enforced |
|---|---|---|
| **PUBLIC prompts** | Hosted MID or LARGE, but only after the cheaper tier's answer failed validation, or that tier errored or timed out | `Router` escalation order |
| **SENSITIVE prompts** | **Nowhere.** LOCAL only. A failure there ends as `SENSITIVE_LOCAL_FAILED`, never an escalation | 1. `TierPolicy` gives SENSITIVE tasks only non-hosted tiers. 2. `TierPolicy.checkAllowed` runs again right before every call. 3. `RouterConfig` refuses a client that reports `isRemote()` on the LOCAL tier |
| **API keys** | Only the `Authorization` header to the endpoint configured for that client, over HTTPS | Read from an env var at construction. Plain HTTP is refused unless the host is loopback, and redirects are not followed |

### What stays on the machine

- **Logs and errors.** `tiergate-core` has no logger. Exceptions and attempt reasons contain an HTTP
  status, host, exception type or validator reason, never the prompt, the response body or a
  key. `Task.toString()` leaves out the prompt. Tests check each of these.
- **The ledger.** It stores metadata only: task id, tier, tokens, cost, outcome, reason and
  latency. It stores no prompt or answer text.
- **Validation.** Every check runs in-process. Generated Java is compiled in memory with
  annotation processing off. It is never written to disk, loaded or run.

### The REST server

- **Listens on 127.0.0.1 only** by default, because it has no caller authentication (see
  below). A test checks that the default address is loopback.
- **Never logs prompts or answers.** Spring MVC logs request and response objects at DEBUG and
  TRACE, so `TaskRequest.toString()` and `TaskResponse.toString()` leave out the prompt and the
  answer. A test runs with MVC logging at TRACE, where values are not truncated, and fails if
  either appears. It was checked to fail when either `toString()` leaks.
- **Error responses never echo what was sent.** Validation errors name the field and the rule.
  Jackson's parse messages, which can quote the input, are replaced. Unexpected errors return
  a bare 500 and log only the exception class. Spring Boot's own error details (message,
  trace, exception) are turned off.
- **Task ids are restricted** to `[A-Za-z0-9._:-]{1,64}`, because they appear in logs and the
  ledger. That rules out line breaks and other log injection.
- **What it does log:** at startup, each tier's model, host and the *name* of its API-key
  variable.

### Known limits

- **`isRemote()` is self-reported.** `OpenAiCompatibleClient` reports it correctly from its
  endpoint. A hand-written `ModelClient` that talks to a remote server must override
  `isRemote()`. If it doesn't, `RouterConfig` cannot tell that it isn't local.
- **The secret scan is pattern-based.** It catches common formats (private keys, AWS, GitHub,
  Slack, Google, Stripe, `sk-` keys, JWTs, bearer headers, quoted secret assignments), not every
  secret.
- **Compiler messages can quote identifiers** from the generated code (a `cannot find symbol`
  error names the symbol), and those messages appear in validation reasons.
- **Compilation has no time limit of its own.** A pathological input could make `javac` slow.
- **Failed calls are costed at 0.** A call that errors or times out is recorded with no tokens
  and no cost. Some providers bill those requests anyway.
- **Missing `usage` is estimated.** If a server omits `usage`, token counts are estimated as
  characters ÷ 4, and that call's cost is approximate.
- **The REST server has no caller authentication.** Anyone who can reach the port can send
  tasks and spend money on the hosted tiers. Put it behind an authenticating proxy, or keep it
  on loopback.
- **The server's ledger is in memory.** It grows with every call and is not bounded, and it is
  lost on restart. Fine for a demo, not for a long-running service.
- **No request rate limit or concurrency limit.** Each request runs on a virtual thread and
  blocks until routing finishes.

## Cost accounting

- **Cost per call:** `inputTokens × inputPricePer1k / 1000 + outputTokens × outputPricePer1k / 1000`,
  in `BigDecimal`, so sums are exact.
- **The LARGE-only estimate** covers PUBLIC tasks only. For each task, it takes the *final
  billed call* (the accepted answer, or the last answer if every tier failed) and prices its
  actual tokens at LARGE rates. It doesn't price every escalation call at LARGE rates, because
  an always-LARGE run would have made one call, not three. Counting every call would overstate
  the savings.
- **SENSITIVE tasks are left out of the comparison**, because they can never run on LARGE. Their
  cost appears separately as `sensitiveCost` and is included in `totalCost`.
- **`savingsPercent`** is `(largeOnlyEstimate − publicCost) / largeOnlyEstimate × 100`,
  rounded half-up to 2 decimals. It can be negative.

## Non-goals

- **Checking that answers are true.** Validators check form: shape, types, compilability, no
  secrets. An invoice extraction with the right fields and the wrong total passes. tiergate
  guarantees that an accepted answer meets its contract, not that it is correct. See the
  [ADR](docs/adr/0001-deterministic-validation.md).
- **Open-ended tasks.** The cascade works where an answer can be checked mechanically. For
  free-form writing there's nothing to check, so there's no principled reason to escalate.
- **LLM-as-judge, voting or confidence scores**, for the reasons in the ADR.
- **Running generated code.** That would need a real sandbox.
- **Streaming, tool calls and multi-turn chat.** Each task is a single prompt and a single answer.
- **Production gateway features:** caller authentication, rate limiting, backoff between
  retries, caching, a persistent ledger. The REST server is a thin layer for trying the router
  over HTTP, not a hardened gateway. The core stays free of framework dependencies.
- **Model quality rankings.** The bench uses fakes on purpose. Its numbers are not claims about
  any real model.

## Development

```bash
mvn test
```

```bash
mvn -q -pl tiergate-core compile exec:java
```

```bash
mvn -q -pl tiergate-server -am test -Dtest=ExamplesTest -Dsurefire.failIfNoSpecifiedTests=false -Dtiergate.writeExamples=true
```

The last command regenerates `tiergate-server/examples/` after a bench task changes.

- **Build:** compiles with `-Xlint:all` and no warnings.
- **Core tests:** cover each validator (passing and failing), the escalation path, a mock hosted
  client that fails the test if a SENSITIVE task reaches it, and the ledger arithmetic, with
  expected figures worked out by hand in comments. The HTTP client is tested against an
  in-process server on 127.0.0.1, with no network.
- **Server tests:** call the running server over real HTTP on a random loopback port. They
  cover every bench task, a SENSITIVE task that must not reach mocked hosted tiers, bad
  requests, the no-prompts-in-logs check, and the shipped YAML: its validators must give
  the same verdicts as the bench's on every bench answer.
- **Bench fixtures:** all bench people, companies and records are fictional. Email addresses
  use reserved `example.*` domains. Test secrets are built by joining string fragments, so the
  repository doesn't trip secret scanners.

## License

[MIT](LICENSE)
