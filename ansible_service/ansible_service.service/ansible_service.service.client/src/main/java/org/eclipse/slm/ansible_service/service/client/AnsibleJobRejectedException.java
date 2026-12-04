package org.eclipse.slm.ansible_service.service.client;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;

/**
 * The ansible_service did not accept a job (error response, unreachable, no instance, no service token), or it is
 * unknown whether it did ({@link #isOutcomeUnknown()}).
 *
 * <p>Deliberately carries no cause and a fixed message ({@code "Ansible service rejected the job (HTTP <status>,
 * <errorCode>)"}, or {@code "Outcome of the ansible job submission is unknown (HTTP <status>, <errorCode>)"}): Feign
 * exceptions contain the request including the Authorization headers, and response bodies may echo request data.
 */
public class AnsibleJobRejectedException extends RuntimeException {

    private final int httpStatus;
    private final AnsibleJobErrorCode errorCode;
    private final boolean outcomeUnknown;

    /** A definite rejection ({@link #isOutcomeUnknown()} is {@code false}). */
    public AnsibleJobRejectedException(int httpStatus, AnsibleJobErrorCode errorCode) {
        this(httpStatus, errorCode, false);
    }

    /** @param outcomeUnknown whether the job may have been created nevertheless, see {@link #isOutcomeUnknown()} */
    public AnsibleJobRejectedException(int httpStatus, AnsibleJobErrorCode errorCode, boolean outcomeUnknown) {
        super((outcomeUnknown ? "Outcome of the ansible job submission is unknown" : "Ansible service rejected the job")
                + " (HTTP " + httpStatus + (errorCode == null ? "" : ", " + errorCode) + ")");
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
        this.outcomeUnknown = outcomeUnknown;
    }

    /** HTTP status of the response; 503 if the service was unreachable or no instance/service token was available. */
    public int getHttpStatus() {
        return httpStatus;
    }

    /** Error code from the problem detail, derived from the status if absent; {@code null} if unknown. */
    public AnsibleJobErrorCode getErrorCode() {
        return errorCode;
    }

    /**
     * {@code true} if the request was sent but its outcome is unknown, i.e. the job <b>may exist</b>: a 2xx response
     * that could not be decoded, or a read timeout / I/O error after the request was sent. {@code false} for definite
     * rejections (HTTP error responses) and for failures before the request was sent (no instance, connection
     * refused, no service-account token). Never re-send the job automatically if this is {@code true}.
     */
    public boolean isOutcomeUnknown() {
        return outcomeUnknown;
    }
}
