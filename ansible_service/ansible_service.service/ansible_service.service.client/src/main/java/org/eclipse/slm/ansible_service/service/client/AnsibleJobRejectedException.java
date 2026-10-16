package org.eclipse.slm.ansible_service.service.client;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;

/**
 * The ansible_service did not accept a job (error response, unreachable, no instance, no service token).
 *
 * <p>Deliberately carries no cause and a fixed message ({@code "Ansible service rejected the job (HTTP <status>,
 * <errorCode>)"}): Feign exceptions contain the request including the Authorization headers, and response bodies
 * may echo request data.
 */
public class AnsibleJobRejectedException extends RuntimeException {

    private final int httpStatus;
    private final AnsibleJobErrorCode errorCode;

    public AnsibleJobRejectedException(int httpStatus, AnsibleJobErrorCode errorCode) {
        super("Ansible service rejected the job (HTTP " + httpStatus
                + (errorCode == null ? "" : ", " + errorCode) + ")");
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
    }

    /** HTTP status of the response; 503 if the service was unreachable or no instance/service token was available. */
    public int getHttpStatus() {
        return httpStatus;
    }

    /** Error code from the problem detail, derived from the status if absent; {@code null} if unknown. */
    public AnsibleJobErrorCode getErrorCode() {
        return errorCode;
    }
}
