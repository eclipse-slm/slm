package org.eclipse.slm.ansible_service.api.model;

public enum AnsibleJobErrorCode {
    RESOURCE_NOT_FOUND,
    SECRET_ACCESS_DENIED,
    REPO_CLONE_FAILED,
    IMAGE_PULL_FAILED,
    IMAGE_NOT_ALLOWED,
    PLAYBOOK_FAILED,
    /** {@code tokenAccess} was requested, which is not supported yet; rejected at job creation (HTTP 400). */
    TOKEN_ACCESS_NOT_SUPPORTED,
    INVALID_REQUEST,
    /**
     * A dependency (resource management or Vault) rejected the caller's authorization while the job's context was
     * resolved at job creation (HTTP 403); no job has been created.
     */
    AUTHORIZATION_FAILED,
    /** A downstream service (resource management, Vault) was unreachable or failed with a server error. */
    DEPENDENCY_UNAVAILABLE,
    /**
     * The playbook returned {@code slm_secret_outputs} but the job has no {@code secretOutputPath}. The secrets are
     * dropped.
     */
    SECRET_OUTPUT_NOT_CONFIGURED,
    SERVICE_RESTARTED,
    INTERNAL_ERROR
}
