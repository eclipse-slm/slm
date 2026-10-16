package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;

/** Job could not be prepared. The message never contains secret values. */
public class JobPreparationException extends RuntimeException {

    private final AnsibleJobErrorCode errorCode;

    public JobPreparationException(AnsibleJobErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public AnsibleJobErrorCode getErrorCode() {
        return errorCode;
    }
}
