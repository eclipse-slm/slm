package org.eclipse.slm.service_management.features.autonomy_policies.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * Entry of the append-only audit log of an autonomy policy.
 *
 * @param policyVersion   version of the policy the entry refers to, if any
 * @param changeRequestId change request the entry refers to, if any
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AutonomyAuditEntry(
        UUID id,
        UUID policyId,
        Integer policyVersion,
        Instant timestamp,
        String actor,
        AutonomyAuditAction action,
        UUID changeRequestId,
        String details
) {
}
