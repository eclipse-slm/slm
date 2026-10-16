package org.eclipse.slm.ansible_service.api.model;

public enum AnsibleJobErrorCode {
    RESOURCE_NOT_FOUND,
    SECRET_ACCESS_DENIED,
    REPO_CLONE_FAILED,
    IMAGE_PULL_FAILED,
    IMAGE_NOT_ALLOWED,
    PLAYBOOK_FAILED,
    TOKEN_ACCESS_NOT_SUPPORTED,
    INVALID_REQUEST,
    /** A downstream service rejected the job's token (e.g. it expired before the job was executed). */
    AUTHORIZATION_FAILED,
    /** A downstream service (resource management, Vault) was unreachable or failed with a server error. */
    DEPENDENCY_UNAVAILABLE,
    SERVICE_RESTARTED,
    INTERNAL_ERROR
}
