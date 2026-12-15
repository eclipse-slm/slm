package org.eclipse.slm.service_management.features.autonomy_policies.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

/**
 * Content of one version of an autonomy policy: which targets it covers, the envelope within which change requests
 * are approved automatically and how automatic approvals are reviewed afterwards. The content hash of a policy version
 * is computed over this object. The format is described by {@code autonomy-policies/autonomy-policy.schema.json}.
 *
 * @param name             display name
 * @param description      optional description
 * @param scope            targets (resources and/or service instances) the policy applies to
 * @param envelope         envelope for {@link AutonomyLevel#ENVELOPE}
 * @param extendedEnvelope optional envelope for {@link AutonomyLevel#EXTENDED_ENVELOPE}; if absent, level 2 uses
 *                         {@code envelope}
 * @param review           review of automatic approvals
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AutonomyPolicySpec(
        String name,
        String description,
        Scope scope,
        Envelope envelope,
        Envelope extendedEnvelope,
        Review review
) {

    /**
     * Targets of the policy. A change request is covered if its target resource or its target service instance is
     * listed here.
     */
    public record Scope(List<UUID> resourceIds, List<UUID> serviceInstanceIds) {
        public Scope {
            resourceIds = resourceIds == null ? List.of() : List.copyOf(resourceIds);
            serviceInstanceIds = serviceInstanceIds == null ? List.of() : List.copyOf(serviceInstanceIds);
        }

        public boolean covers(UUID resourceId, UUID serviceInstanceId) {
            return (resourceId != null && resourceIds.contains(resourceId))
                    || (serviceInstanceId != null && serviceInstanceIds.contains(serviceInstanceId));
        }

        public boolean overlaps(Scope other) {
            return resourceIds.stream().anyMatch(other.resourceIds::contains)
                    || serviceInstanceIds.stream().anyMatch(other.serviceInstanceIds::contains);
        }
    }

    /**
     * Envelope: the conditions a change request has to meet to be approved automatically. All conditions must hold.
     *
     * @param maxRiskClass     highest risk class that may be approved automatically
     * @param allowedActions   actions of a change request that may be approved automatically (e.g. {@code UPDATE});
     *                         absent means {@code UPDATE} only
     * @param allowedChanges   keys that may be changed, with their allowed values; a change request must contain
     *                         structured changes recorded by the SLM and every key must be listed here (e.g.
     *                         {@code version} with the allowed version ids, {@code option.<serviceOptionId>})
     * @param rateLimit        optional limit of automatic approvals per target and time window
     * @param requiredEvidence evidence the change request must carry (e.g. a green test report)
     * @param allowStacking    if false (default), no change is approved automatically while an earlier automatic
     *                         approval on the same target is not yet reviewed
     * @param executionGate    optional gate the deployment job waits for (e.g. production window); passed on
     *                         unchanged to the job of the change request
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Envelope(
            Integer maxRiskClass,
            List<String> allowedActions,
            List<AllowedChange> allowedChanges,
            RateLimit rateLimit,
            List<RequiredEvidence> requiredEvidence,
            Boolean allowStacking,
            JsonNode executionGate
    ) {
        public Envelope {
            allowedChanges = allowedChanges == null ? List.of() : List.copyOf(allowedChanges);
            requiredEvidence = requiredEvidence == null ? List.of() : List.copyOf(requiredEvidence);
        }

        public boolean stackingAllowed() {
            return Boolean.TRUE.equals(allowStacking);
        }

        public List<String> effectiveAllowedActions() {
            return allowedActions == null || allowedActions.isEmpty() ? List.of("UPDATE") : allowedActions;
        }
    }

    /**
     * A key that may be changed. For numeric values {@code min}, {@code max} and {@code maxStep} (absolute difference
     * between old and new value) apply; alternatively {@code allowedValues} lists the permitted values.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AllowedChange(
            String key,
            Double min,
            Double max,
            Double maxStep,
            List<String> allowedValues
    ) {
    }

    /**
     * At most {@code maxChanges} automatic approvals per target within {@code window} (ISO-8601 duration, e.g.
     * {@code PT8H}).
     */
    public record RateLimit(int maxChanges, String window) {
    }

    /**
     * Evidence of the given type (e.g. {@code STAGING_TEST}, {@code KPI}, {@code TEST_REPORT}) with the given status
     * (e.g. {@code PASSED}); comparison ignores case. Only evidence recorded by the SLM counts, unless
     * {@code acceptRequesterEvidence} is true (then the requester's own statement is trusted, an explicit decision of
     * whoever approves the policy).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RequiredEvidence(String type, String status, Boolean acceptRequesterEvidence) {
        public boolean requesterEvidenceAccepted() {
            return Boolean.TRUE.equals(acceptRequesterEvidence);
        }
    }

    /**
     * Review of automatic approvals.
     *
     * @param window       ISO-8601 duration within which a human has to confirm or revert an automatically approved
     *                     change; without a window, no review is required
     * @param onOverdue    action when the window has passed, default {@link OverdueReviewAction#LOWER_TO_PROPOSE_ONLY}
     * @param notifyUserIds Keycloak user ids that are informed about automatic approvals, escalations and overdue reviews
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Review(String window, OverdueReviewAction onOverdue, List<String> notifyUserIds) {
        public Review {
            onOverdue = onOverdue == null ? OverdueReviewAction.LOWER_TO_PROPOSE_ONLY : onOverdue;
            notifyUserIds = notifyUserIds == null ? List.of() : List.copyOf(notifyUserIds);
        }
    }
}
