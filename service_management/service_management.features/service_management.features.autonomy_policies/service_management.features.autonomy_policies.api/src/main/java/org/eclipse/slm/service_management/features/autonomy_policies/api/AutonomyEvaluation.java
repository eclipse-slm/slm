package org.eclipse.slm.service_management.features.autonomy_policies.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Result of evaluating a change proposal against the autonomy policy of its target.
 *
 * @param approverRef   {@code policy:<id>@<version>} if approved automatically
 * @param reviewDueAt   deadline for the human review of an automatic approval, null if no review is required
 * @param reasons       why a human has to decide (for {@link AutonomyDecision#REQUIRE_HUMAN})
 * @param executionGate gate of the applied envelope, to be passed on to the deployment job
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AutonomyEvaluation(
        AutonomyDecision decision,
        UUID policyId,
        Integer policyVersion,
        AutonomyLevel autonomyLevel,
        String approverRef,
        Instant reviewDueAt,
        List<String> reasons,
        JsonNode executionGate
) {
    public static AutonomyEvaluation abstain() {
        return new AutonomyEvaluation(AutonomyDecision.ABSTAIN, null, null, null, null, null, List.of(), null);
    }
}
