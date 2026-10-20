package org.eclipse.slm.resource_management.common.exceptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * HTTP status with which the resource management answers when the ansible_service rejected a job: 400 for invalid
 * requests, 403 for authorization failures (401/403), 404 if something referenced was not found, 503 otherwise
 * (service unavailable, overloaded or failing).
 */
public final class AnsibleJobRejectionStatus {

    private AnsibleJobRejectionStatus() {
    }

    /** The status for the HTTP status {@code ansibleServiceStatus} of the ansible_service (0 if it was not reached). */
    public static HttpStatus of(int ansibleServiceStatus) {
        return switch (ansibleServiceStatus) {
            case 400 -> HttpStatus.BAD_REQUEST;
            case 401, 403 -> HttpStatus.FORBIDDEN;
            case 404 -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }

    /**
     * A {@link ResponseStatusException} with the mapped status and {@code reason}, without cause (the message of the
     * rejection is already sanitized and must not be extended by client exceptions).
     */
    public static ResponseStatusException toResponseStatusException(int ansibleServiceStatus, String reason) {
        return new ResponseStatusException(of(ansibleServiceStatus), reason);
    }
}
