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
     * Whether the change request only takes every affected service instance back to its directly previous version
     * (e.g. a rollout in mode "rollback to previous"). Such a change needs no approval; for agents the limit of
     * rollbacks per instance and day applies. Handlers of single-instance rollbacks need not implement it.
     */
    default boolean isRollbackToPrevious(ChangeRequest changeRequest) {
        return false;
    }
}
