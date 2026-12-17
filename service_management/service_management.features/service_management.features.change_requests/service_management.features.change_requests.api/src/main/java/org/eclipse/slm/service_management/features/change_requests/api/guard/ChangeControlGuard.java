package org.eclipse.slm.service_management.features.change_requests.api.guard;

/**
 * Checked by the service deployment before it starts a job: on a resource under change control an operation that
 * needs approval only runs as part of the execution of an approved change request. Also checks that persons outside a
 * change request execution have the role {@code slm-operator} (agents do not).
 */
public interface ChangeControlGuard {

    /**
     * @throws ChangeRequestRequiredException (409) if the operation needs an approved change request
     * @throws org.springframework.security.access.AccessDeniedException if the caller may not start jobs
     */
    void check(ServiceOperation operation);
}
