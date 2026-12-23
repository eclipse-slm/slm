package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.Evidence;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.springframework.security.core.Authentication;

/**
 * Carries out the actions of change requests. The service management brings the handler for DEPLOY, UPDATE, ROLLBACK
 * and UNDEPLOY; other features add their own (e.g. ROLLOUT for fleet rollouts). Exactly one handler per action.
 */
public interface ChangeRequestActionHandler {

    boolean supports(ChangeRequestAction action);

    /**
     * Validates the request and resolves its target with the rights of the requester (throws
     * {@code ResponseStatusException} / {@code AccessDeniedException} if the target does not exist or the requester
     * has no rights on it).
     */
    ResolvedTarget resolve(ChangeRequestCreateRequest request, Authentication requester);

    /**
     * Hash over everything the approval covers (version content, option values, target set, …). Computed on submit
     * and again right before the execution; a difference means the content changed after the decision and the change
     * request fails. Null if the content cannot be fixed (e.g. a version without content hash): such a change
     * request is never executed.
     */
    String contentHash(ChangeRequest changeRequest);

    /**
     * Diff of what the change does, built by the service management (not taken from the requester): e.g. the content
     * of the current version against the target version as unified diff. Null if there is nothing to show.
     */
    default String diff(ChangeRequest changeRequest) {
        return null;
    }

    /**
     * Ids of the service options in the request whose values are secret (e.g. passwords): they are kept for the
     * execution but never shown (masked in responses and in the list of changes, old and new value).
     *
     * @param target the target of the request as resolved by {@link #resolve}
     */
    default java.util.Set<String> secretOptionIds(ChangeRequestCreateRequest request, ResolvedTarget target) {
        return java.util.Set.of();
    }

    /**
     * Values the service options have on the target now, by option id: the old values of the option changes. Empty if
     * there are none (e.g. a new instance).
     */
    default java.util.Map<String, String> currentOptionValues(ResolvedTarget target) {
        return java.util.Map.of();
    }

    /**
     * What the service management itself knows about the change from earlier runs, e.g. the result of the checks after
     * the same change on another target. Asked on submission, right before the approval rules and policies decide;
     * recorded as evidence of the SLM.
     */
    default java.util.List<Evidence> evidence(ChangeRequest changeRequest) {
        return java.util.List.of();
    }

    /**
     * Starts the approved change request with the identity of the SLM ({@code slm-system}; the rights of requester
     * and approvers were checked at the decision). Runs inside {@link
     * org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope}.
     */
    ExecutionResult execute(ChangeRequest changeRequest, Authentication executor);

    /**
     * A service instance that a change request takes back to a version of its offering.
     *
     * @param serviceOfferingId        offering of the version (for its content hash)
     * @param serviceOfferingVersionId version the instance goes back to
     */
    record RollbackTarget(java.util.UUID serviceInstanceId, java.util.UUID serviceOfferingId,
                          java.util.UUID serviceOfferingVersionId) {
    }

    /**
     * If the change request only takes service instances back to earlier versions (e.g. a rollout back to a version
     * or to the previous versions): every affected instance with the version it goes back to; empty otherwise (the
     * default). The targets have to cover exactly the affected service instances of the change request. The change
     * management then applies the rule of single-instance rollbacks to every target: no approval if a person asks and
     * every target already ran its version with the same content; for agents only if that version is the directly
     * previous one of every target and within the limit of rollbacks per instance and day. If one target fails the
     * rule, the change request needs an approval. Asked on submission. Single ROLLBACK change requests follow the same
     * rule without it.
     */
    default java.util.List<RollbackTarget> rollbackTargets(ChangeRequest changeRequest) {
        return java.util.List.of();
    }

    /**
     * Status of a change request that is EXECUTING for some time, asked periodically with the identity of the SLM.
     * Empty (the default): the handler does not tell, e.g. because it completes the change request itself (a rollout);
     * such change requests are left alone.
     */
    default java.util.Optional<ExecutionStatus> executionStatus(ChangeRequest changeRequest, Authentication executor) {
        return java.util.Optional.empty();
    }

    /**
     * What a change request without a single target (e.g. a rollout) does to one of its targets: the service instance,
     * its resource and offering, and the version it changes from and to. For a change of the resource itself (a
     * firmware update) only the resource and the version texts are set.
     *
     * @param fromVersion firmware version the SLM knows of the resource, null if unknown or not a firmware update
     * @param toVersion   firmware version after the change, null if unknown or not a firmware update
     */
    record TargetChange(java.util.UUID serviceInstanceId, java.util.UUID resourceId, java.util.UUID serviceOfferingId,
                        java.util.UUID fromVersionId, java.util.UUID toVersionId, String fromVersion,
                        String toVersion) {

        public TargetChange(java.util.UUID serviceInstanceId, java.util.UUID resourceId,
                            java.util.UUID serviceOfferingId, java.util.UUID fromVersionId,
                            java.util.UUID toVersionId) {
            this(serviceInstanceId, resourceId, serviceOfferingId, fromVersionId, toVersionId, null, null);
        }

        public static TargetChange ofFirmware(java.util.UUID resourceId, String fromVersion, String toVersion) {
            return new TargetChange(null, resourceId, null, null, null, fromVersion, toVersion);
        }
    }

    /**
     * What a change request without a single target does to each of its targets.
     *
     * @param action  the action as for a single target ({@code UPDATE} or {@code ROLLBACK} for a rollout,
     *                {@code FIRMWARE_UPDATE} for firmware)
     * @param targets every affected service instance, or every resource whose firmware is updated
     */
    record PerTargetChanges(ChangeRequestAction action, java.util.List<TargetChange> targets) {
        public PerTargetChanges {
            targets = targets == null ? java.util.List.of() : java.util.List.copyOf(targets);
        }
    }

    /**
     * For a change request without a single target (e.g. a rollout) and for firmware updates: what it does to each
     * target, so that it can be checked like a set of single changes (e.g. by an autonomy policy). Empty if unknown or not such a change request
     * (the default).
     */
    default java.util.Optional<PerTargetChanges> perTargetChanges(ChangeRequest changeRequest) {
        return java.util.Optional.empty();
    }
}
