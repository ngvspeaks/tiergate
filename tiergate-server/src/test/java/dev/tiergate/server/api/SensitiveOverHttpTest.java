package dev.tiergate.server.api;

import static dev.tiergate.server.api.ApiClient.task;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.tiergate.model.Completion;
import dev.tiergate.model.ModelClient;
import dev.tiergate.model.Tier;
import dev.tiergate.router.RouterConfig;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;

/**
 * A SENSITIVE task whose LOCAL answer fails validation, sent over HTTP: it must fail with
 * SENSITIVE_LOCAL_FAILED and the hosted tiers must never be called. A PUBLIC task with the
 * same LOCAL failure escalates, which shows the hosted clients really are wired in.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class SensitiveOverHttpTest {

    static final AtomicInteger HOSTED_CALLS = new AtomicInteger();

    /** A hosted client that counts calls and answers validly, so a leak would look like a success. */
    static final class Hosted implements ModelClient {
        @Override
        public Completion complete(String prompt) {
            HOSTED_CALLS.incrementAndGet();
            return new Completion("positive", 10, 1);
        }

        @Override
        public boolean isRemote() {
            return true;
        }
    }

    @TestConfiguration
    static class Clients {
        @Bean
        @Primary
        RouterConfig scriptedRouterConfig() {
            return RouterConfig.builder()
                    .tier(Tier.LOCAL, prompt -> new Completion("not a sentiment", 10, 3))
                    .tier(Tier.MID, new Hosted())
                    .tier(Tier.LARGE, new Hosted())
                    .build();
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private RouterConfig config;

    @Test
    void sensitiveTaskFailsOnLocalAndNeverReachesAHostedTier() {
        assertEquals(3, config.configuredTiers().size(), "the scripted config must be the one in use");
        ApiClient api = new ApiClient(port);
        HOSTED_CALLS.set(0);

        ApiClient.Response sensitive = api.postJson("/v1/tasks",
                task("s-1", "Rate this private note.", "SENSITIVE", "sentiment"));

        assertEquals(422, sensitive.status());
        JsonNode body = sensitive.json();
        assertEquals("SENSITIVE_LOCAL_FAILED", body.get("failureReason").asString());
        assertEquals(1, body.get("attempts").size());
        assertEquals("LOCAL", body.get("attempts").get(0).get("tier").asString());
        assertEquals(0, HOSTED_CALLS.get());

        ApiClient.Response pub = api.postJson("/v1/tasks",
                task("p-1", "Rate this public review.", "PUBLIC", "sentiment"));

        assertEquals(200, pub.status());
        assertEquals("MID", pub.json().get("tier").asString());
        assertEquals(1, HOSTED_CALLS.get());
    }
}
