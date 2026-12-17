package org.eclipse.slm.service_management.features.change_requests.api.spi;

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
     * Ids of the service options in the request whose values are secret (e.g. passwords): they are kept for the
     * execution but never shown (masked in responses and in the list of changes).
     */
    default java.util.Set<String> secretOptionIds(ChangeRequestCreateRequest request) {
        return java.util.Set.of();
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
     * What a change request without a single target (e.g. a rollout) does to one of its targets: the service instance,
     * its resource and offering, and the version it changes from and to.
     */
    record TargetChange(java.util.UUID serviceInstanceId, java.util.UUID resourceId, java.util.UUID serviceOfferingId,
                        java.util.UUID fromVersionId, java.util.UUID toVersionId) {
    }

    /**
     * What a change request without a single target does to each of its targets.
     *
     * @param action  the action as for a single target ({@code UPDATE} or {@code ROLLBACK} for a rollout)
     * @param targets every affected service instance
     */
    record PerTargetChanges(ChangeRequestAction action, java.util.List<TargetChange> targets) {
        public PerTargetChanges {
            targets = targets == null ? java.util.List.of() : java.util.List.copyOf(targets);
        }
    }

    /**
     * For a change request without a single target (e.g. a rollout): what it does to each target, so that it can be
     * checked like a set of single changes (e.g. by an autonomy policy). Empty if unknown or not such a change request
     * (the default).
     */
    default java.util.Optional<PerTargetChanges> perTargetChanges(ChangeRequest changeRequest) {
        return java.util.Optional.empty();
    }
}
