package org.eclipse.slm.service_management.features.autonomy_policies.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * One version of an autonomy policy as exchanged over the API and rolled out to other consumers (e.g. a local guard
 * on an edge device). {@code policyId} is stable across versions; {@code contentHash} is the SHA-256 (hex) of the
 * canonical JSON of {@code spec}, so a consumer can verify offline which version it holds.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AutonomyPolicy(
        UUID policyId,
        int version,
        AutonomyPolicyStatus status,
        String contentHash,
        String createdBy,
        Instant createdAt,
        String approvedBy,
        Instant approvedAt,
        AutonomyPolicySpec spec
) {

    /** Reference used as approver of automatically approved change requests: {@code policy:<policyId>@<version>}. */
    public String approverRef() {
        return approverRef(policyId, version);
    }

    public static String approverRef(UUID policyId, int version) {
        return "policy:" + policyId + "@" + version;
    }

    /** Parses the policy id of an approver reference, or returns null if it is no policy reference. */
    public static UUID policyIdOfApproverRef(String approverRef) {
        if (approverRef == null || !approverRef.startsWith("policy:") || !approverRef.contains("@")) {
            return null;
        }
        try {
            return UUID.fromString(approverRef.substring("policy:".length(), approverRef.lastIndexOf('@')));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
