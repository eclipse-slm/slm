package org.eclipse.slm.service_management.features.autonomy_policies.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Current autonomy level of the targets of an autonomy policy and who set it.
 */
public record AutonomyLevelState(
        UUID policyId,
        AutonomyLevel level,
        String changedBy,
        Instant changedAt,
        String reason
) {
}
