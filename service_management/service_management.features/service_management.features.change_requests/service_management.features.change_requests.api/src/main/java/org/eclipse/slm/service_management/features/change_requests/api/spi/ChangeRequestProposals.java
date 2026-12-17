package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest;
import org.springframework.security.core.Authentication;

import java.util.UUID;

/**
 * For features that create change requests as part of their own operations (e.g. a rollout creates one change
 * request for all its targets): the same rules as {@code POST /change-requests} and
 * {@code POST /change-requests/{id}/withdraw}, with the authentication of the person or agent that asked for it.
 */
public interface ChangeRequestProposals {

    /**
     * Creates the change request and, unless {@code request.submit()} is false, submits it (approval rules, and the
     * execution if it is approved right away and executed on approval).
     */
    ChangeRequest propose(ChangeRequestCreateRequest request, Authentication requester);

    /** Withdraws the change request (only its requester or an administrator). */
    ChangeRequest withdraw(UUID changeRequestId, Authentication caller);
}
