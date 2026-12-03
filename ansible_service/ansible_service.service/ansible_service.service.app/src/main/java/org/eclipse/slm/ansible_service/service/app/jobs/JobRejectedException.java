package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;

/**
 * The job's context could not be resolved when the job was created: no job has been stored. Mapped to an HTTP status
 * by {@link JobRestExceptionHandler}.
 *
 * <p>Like {@code JobPreparationException}, the message is sanitized (never secret values, tokens or messages of
 * Feign/Vault exceptions) and the exception deliberately carries no cause.
 */
public class JobRejectedException extends RuntimeException {

    private final AnsibleJobErrorCode errorCode;

    public JobRejectedException(AnsibleJobErrorCode errorCode, String message) {
        super(message, null);
        this.errorCode = errorCode;
    }

    public AnsibleJobErrorCode getErrorCode() {
        return errorCode;
    }
}
