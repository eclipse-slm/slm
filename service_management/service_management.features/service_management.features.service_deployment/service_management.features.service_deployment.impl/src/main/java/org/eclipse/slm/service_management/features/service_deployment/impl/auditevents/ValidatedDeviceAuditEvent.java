package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** A submitted device audit event after validation: required fields set, types parsed, strings trimmed. */
public record ValidatedDeviceAuditEvent(
        UUID eventId,
        Instant occurredAt,
        String source,
        String actor,
        String action,
        String policyId,
        String policyVersion,
        String policyHash,
        String fromVersion,
        String toVersion,
        String summary,
        UUID orderId,
        UUID changeRequestId,
        UUID jobId,
        Map<String, Object> details,
        Map<String, Object> additionalFields
) {
}
