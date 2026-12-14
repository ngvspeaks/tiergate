# ADR 0002: Separate server module, and Jackson 3 in the core

- **Status:** Accepted
- **Date:** 2026-12-14

## Context

tiergate started as a single library with two dependencies: Jackson and JUnit 5. A REST
layer on Spring Boot was always planned as a later, separate step. Adding it raised two
questions.

1. **Where does the Spring code go?** The core's small dependency footprint is a feature.
   Someone who only wants the router should not have to bring in a web framework.
2. **Which Jackson?** Spring Boot 4.2, the current release line, is built on Jackson 3, whose
   packages moved from `com.fasterxml.jackson` to `tools.jackson`. The core used Jackson 2.
   The JSON code that cares is small: the JSON shape validator, the OpenAI-compatible
   client and the live demo.

## Decision

- **Two Maven modules under a plain aggregator.**
  - `tiergate-core` is the library: routing, validation, ledger, HTTP client, bench and
    demo. It depends on `jackson-databind` only.
  - `tiergate-server` is the Spring Boot application. It depends on `tiergate-core` and the
    Spring Web MVC starter, and holds all configuration binding and HTTP code.
  - The root `pom.xml` does **not** inherit from `spring-boot-starter-parent`. Only the server
    imports Spring Boot's dependency BOM, so no Spring version management or plugin
    configuration leaks into the core.
- **The core cannot depend on Spring.** A `maven-enforcer-plugin` rule in `tiergate-core`
  bans `org.springframework*`. Adding `spring-core` to the core was checked to fail the build
  with the message "tiergate-core must not depend on Spring".
- **Spring Boot 4.2, and the core moves to Jackson 3.** The core's JSON code was migrated
  (`tools.jackson` packages, `JacksonException`, `isString()`/`asString()`). The root pom
  pins Jackson 3.1.8 and JUnit 6.1.3, the versions Spring Boot 4.2.0 manages, so the core and
  the server resolve the same versions.
- **The server stays thin.** Policy, escalation, validation and costing remain in the core.
  The server maps YAML to core objects at startup and HTTP to `Router.route()` at runtime.

## Reasons

- **One JSON stack.** With the core on Jackson 3, the server's classpath has a single Jackson
  (`jackson-databind` 3.x; annotations stay in `com.fasterxml.jackson.annotation`, as they do
  for every Jackson 3 user). Two stacks side by side would work, but they double the JSON
  code on the classpath and invite subtle mistakes, like annotating a type for one mapper
  while the other serializes it.
- **Current line, not the previous one.** Starting a new layer on the previous Spring Boot
  line would mean a framework migration soon after, and that line is out of open-source
  support or close to it.
- **The migration was small and checkable.** Four core source files changed, and two test
  files needed only new imports and the `asText()` to `asString()` rename. The bench output,
  which is copied into the README, was diffed before and after and is identical, and all 204
  core tests passed.
- **A separate module makes the boundary a build rule, not a convention.** Package names alone
  would not stop a Spring import from creeping into the router. The enforcer rule does.

## Consequences

- **Library users need Jackson 3.** A project that depends on `tiergate-core` and is still on
  Jackson 2 gets both, since they live in different packages and can coexist, but that is the
  very duplication this ADR avoids for the server.
- **Versions are kept in step by hand.** When Spring Boot is upgraded, `jackson.version` and
  `junit.version` in the root pom should move to the versions it manages.
  The server's dependency tree (`mvn -pl tiergate-server -am dependency:tree`) should then
  still show one `jackson-databind`.
- **JUnit moved to 6** for the same reason: Spring Boot 4.2 manages JUnit Jupiter 6. Test code
  did not need changes.
- **Building only the server needs the core.** Use `-am` (`mvn -pl tiergate-server -am ...`)
  or `mvn install` first.
- **The server must add its own guarantees on top of the core's.** The core never logs.
  Spring does, so the server's request and response types hide prompts and answers in
  `toString()`, and its error handling never echoes request values. Those are tested in the
  server module.

## Alternatives considered

- **Spring Boot 4.2 with the core on Jackson 2:** no change to the core, but two JSON stacks
  in the server. Rejected for the reasons above.
- **Spring Boot 3.5 with Jackson 2 throughout:** no migration now, but it starts the server on
  the previous line. Rejected.
- **One module with Spring as an optional dependency:** fewer poms, but nothing would stop core
  classes from importing Spring, and library users would see Spring in the published pom.
  Rejected.
- **A lighter HTTP stack (the JDK's `HttpServer`, or a micro-framework):** fewer dependencies,
  but the plan called for Spring Boot. Configuration binding, startup validation and error
  handling come from it.

## Revisit when

- Library users ask for Jackson 2 support. A small adapter module would be cheaper than
  moving the core back.
- The server needs features beyond a thin layer (authentication, persistence, rate limiting).
  These belong in the server module or in front of it, never in the core.
