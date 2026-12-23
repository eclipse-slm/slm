package org.eclipse.slm.service_management.features.autonomy_policies.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.UUID;

/**
 * Content of one version of an autonomy policy: which targets it covers, the envelope within which change requests
 * are approved automatically and how automatic approvals are reviewed afterwards. The content hash of a policy version
 * is computed over this object. The format is described by {@code autonomy-policies/autonomy-policy.schema.json}.
 *
 * @param name             display name
 * @param description      optional description
 * @param scope            targets (resources, service instances and/or service offerings) the policy applies to
 * @param envelope         envelope for {@link AutonomyLevel#ENVELOPE}
 * @param review           review of automatic approvals
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AutonomyPolicySpec(
        String name,
        String description,
        Scope scope,
        Envelope envelope,
        Review review
) {

    /**
     * Action of firmware updates of devices, single or as a rollout. An action of its own: a policy that allows
     * {@code UPDATE} or {@code ROLLOUT} never approves firmware. Covers only devices listed in
     * {@link Scope#resourceIds}.
     */
    public static final String ACTION_FIRMWARE_UPDATE = "FIRMWARE_UPDATE";

    /**
     * Targets of the policy. A change request is covered if its target resource, its target service instance or the
     * service offering of its target is listed here.
     *
     * <p>{@code serviceOfferingIds} covers every instance of the offering (whatever its version) and deployments of
     * it. Unlike instance ids it is known before deployment, so a policy that ships with an offering version is scoped
     * this way. An empty list is left out of the JSON, so the content hash of a policy without offering ids is the same
     * as before the field existed.
     *
     * <p>{@link #overlaps} compares ids of the same kind only. Whether a resource or an offering contains a listed
     * instance depends on the deployments at the time of a change, so a target covered by more than one approved
     * policy is handled at evaluation: no automatic approval, and no effective policy.
     */
    public record Scope(
            List<UUID> resourceIds,
            List<UUID> serviceInstanceIds,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<UUID> serviceOfferingIds
    ) {
        public Scope {
            resourceIds = resourceIds == null ? List.of() : List.copyOf(resourceIds);
            serviceInstanceIds = serviceInstanceIds == null ? List.of() : List.copyOf(serviceInstanceIds);
            serviceOfferingIds = serviceOfferingIds == null ? List.of() : List.copyOf(serviceOfferingIds);
        }

        public Scope(List<UUID> resourceIds, List<UUID> serviceInstanceIds) {
            this(resourceIds, serviceInstanceIds, null);
        }

        public boolean listsNothing() {
            return resourceIds.isEmpty() && serviceInstanceIds.isEmpty() && serviceOfferingIds.isEmpty();
        }

        public boolean covers(UUID resourceId, UUID serviceInstanceId) {
            return covers(resourceId, serviceInstanceId, null);
        }

        /** Whether the target with the given resource, service instance and service offering (each may be null) is covered. */
        public boolean covers(UUID resourceId, UUID serviceInstanceId, UUID serviceOfferingId) {
            return (resourceId != null && resourceIds.contains(resourceId))
                    || (serviceInstanceId != null && serviceInstanceIds.contains(serviceInstanceId))
                    || (serviceOfferingId != null && serviceOfferingIds.contains(serviceOfferingId));
        }

        /** Whether both scopes list the same resource, the same service instance or the same service offering. */
        public boolean overlaps(Scope other) {
            return resourceIds.stream().anyMatch(other.resourceIds::contains)
                    || serviceInstanceIds.stream().anyMatch(other.serviceInstanceIds::contains)
                    || serviceOfferingIds.stream().anyMatch(other.serviceOfferingIds::contains);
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
     * @param maxTargets       most service instances or devices a change with several targets (a rollout) may change to be
     *                         approved automatically; absent means such changes are never approved automatically
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Envelope(
            Integer maxRiskClass,
            List<String> allowedActions,
            List<AllowedChange> allowedChanges,
            RateLimit rateLimit,
            List<RequiredEvidence> requiredEvidence,
            Boolean allowStacking,
            Integer maxTargets
    ) {
        public Envelope {
            allowedChanges = allowedChanges == null ? List.of() : List.copyOf(allowedChanges);
            requiredEvidence = requiredEvidence == null ? List.of() : List.copyOf(requiredEvidence);
        }

        public Envelope(Integer maxRiskClass, List<String> allowedActions, List<AllowedChange> allowedChanges,
                        RateLimit rateLimit, List<RequiredEvidence> requiredEvidence, Boolean allowStacking) {
            this(maxRiskClass, allowedActions, allowedChanges, rateLimit, requiredEvidence, allowStacking, null);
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
     *
     * @param maxVersionJump only for the key {@link #KEY_FIRMWARE}, and required there: largest step of a firmware
     *                       update. Downgrades, pre-releases and versions that cannot be compared are never allowed.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AllowedChange(
            String key,
            Double min,
            Double max,
            Double maxStep,
            List<String> allowedValues,
            VersionJump maxVersionJump
    ) {
        /** Firmware version of a device, changed by the action {@link #ACTION_FIRMWARE_UPDATE}. */
        public static final String KEY_FIRMWARE = "firmware";

        public AllowedChange(String key, Double min, Double max, Double maxStep, List<String> allowedValues) {
            this(key, min, max, maxStep, allowedValues, null);
        }
    }

    /** Largest step between two versions {@code major.minor.patch}; each value includes the smaller ones. */
    public enum VersionJump {
        PATCH, MINOR, MAJOR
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
