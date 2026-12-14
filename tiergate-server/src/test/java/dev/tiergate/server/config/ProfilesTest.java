package dev.tiergate.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.tiergate.bench.BenchCase;
import dev.tiergate.bench.BenchTasks;
import dev.tiergate.model.Tier;
import dev.tiergate.router.Router;
import dev.tiergate.router.RouterConfig;
import dev.tiergate.router.RoutingResult;
import dev.tiergate.validate.ValidatorRegistry;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** The shipped application.yml and application-fake.yml, loaded as the app would load them. */
class ProfilesTest {

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
    class DefaultProfile {

        @Autowired
        RouterConfig config;

        @Autowired
        ValidatorRegistry validators;

        @Test
        void localOnlyOnOllama() {
            assertEquals(List.of(Tier.LOCAL), List.copyOf(config.configuredTiers()));
            assertFalse(config.client(Tier.LOCAL).orElseThrow().isRemote());
        }

        @Test
        void shippedValidatorsBehaveExactlyLikeTheBenchValidators() {
            // Every bench answer gets the same verdict from the YAML-defined registry as from
            // the core's own BenchTasks.validators(), so YAML and code cannot drift apart.
            ValidatorRegistry core = BenchTasks.validators();
            for (BenchCase c : BenchTasks.all()) {
                String id = c.task().validatorId();
                for (String answer : List.of(c.goodAnswer(), c.badAnswer())) {
                    assertEquals(core.get(id).validate(answer), validators.get(id).validate(answer),
                            c.task().id() + " via " + id);
                }
            }
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
    @ActiveProfiles("fake")
    class FakeProfile {

        @Autowired
        RouterConfig config;

        @Autowired
        Router router;

        @Test
        void allThreeTiersAreFakes() {
            assertEquals(List.of(Tier.LOCAL, Tier.MID, Tier.LARGE), List.copyOf(config.configuredTiers()));
        }

        @Test
        void routesBenchTasksLikeTheCoreBench() {
            for (BenchCase c : BenchTasks.all()) {
                RoutingResult r = router.route(c.task());
                if (c.task().isSensitive()) {
                    r.attempts().forEach(a -> assertEquals(Tier.LOCAL, a.tier(), c.task().id()));
                    assertEquals(c.difficulty() <= BenchTasks.LOCAL_SKILL, r instanceof RoutingResult.Routed,
                            c.task().id());
                } else if (c.difficulty() <= BenchTasks.LARGE_SKILL) {
                    Tier expected = Tier.values()[c.difficulty() - 1];
                    assertEquals(expected, assertInstanceOf(RoutingResult.Routed.class, r).tier(), c.task().id());
                } else {
                    assertTrue(r instanceof RoutingResult.Failed, c.task().id());
                }
            }
        }
    }
}
