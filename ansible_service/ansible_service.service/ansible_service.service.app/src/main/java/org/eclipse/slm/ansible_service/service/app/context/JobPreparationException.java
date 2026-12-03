package org.eclipse.slm.ansible_service.service.app.context;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;

/**
 * Job could not be prepared. The message never contains secret values and the exception deliberately carries
 * no cause: messages of {@code FeignResponseException} contain the full request incl. the
 * {@code Authorization: Bearer ...} header, and {@code VaultRuntimeException}s can contain Vault tokens. Only
 * sanitized information (HTTP status, exception class name, see {@link PreparationErrors}) is put into the message.
 */
public class JobPreparationException extends RuntimeException {

    private final AnsibleJobErrorCode errorCode;

    public JobPreparationException(AnsibleJobErrorCode errorCode, String message) {
        super(message, null);
        this.errorCode = errorCode;
    }

    public AnsibleJobErrorCode getErrorCode() {
        return errorCode;
    }
}
