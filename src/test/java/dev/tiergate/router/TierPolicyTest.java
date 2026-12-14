package dev.tiergate.router;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.tiergate.model.Sensitivity;
import dev.tiergate.model.Task;
import dev.tiergate.model.TaskType;
import dev.tiergate.model.Tier;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class TierPolicyTest {

    private final TierPolicy policy = new TierPolicy();
    private final Task publicTask = new Task("p", TaskType.FREE_TEXT, "x", Sensitivity.PUBLIC, "v");
    private final Task sensitiveTask = new Task("s", TaskType.FREE_TEXT, "x", Sensitivity.SENSITIVE, "v");

    @Test
    void publicTaskMayUseEveryConfiguredTierCheapestFirst() {
        assertEquals(List.of(Tier.LOCAL, Tier.MID, Tier.LARGE),
                policy.allowedTiers(publicTask, List.of(Tier.LARGE, Tier.LOCAL, Tier.MID)));
        assertEquals(List.of(Tier.MID, Tier.LARGE),
                policy.allowedTiers(publicTask, EnumSet.of(Tier.MID, Tier.LARGE)));
    }

    @Test
    void sensitiveTaskIsLimitedToLocal() {
        assertEquals(List.of(Tier.LOCAL), policy.allowedTiers(sensitiveTask, EnumSet.allOf(Tier.class)));
    }

    @Test
    void sensitiveTaskHasNoTierWhenLocalIsNotConfigured() {
        assertEquals(List.of(), policy.allowedTiers(sensitiveTask, EnumSet.of(Tier.MID, Tier.LARGE)));
    }

    @Test
    void checkAllowedRejectsHostedTierForSensitiveTask() {
        assertDoesNotThrow(() -> policy.checkAllowed(sensitiveTask, Tier.LOCAL));
        assertThrows(PolicyViolationException.class, () -> policy.checkAllowed(sensitiveTask, Tier.MID));
        assertThrows(PolicyViolationException.class, () -> policy.checkAllowed(sensitiveTask, Tier.LARGE));
        assertDoesNotThrow(() -> policy.checkAllowed(publicTask, Tier.LARGE));
    }
}
