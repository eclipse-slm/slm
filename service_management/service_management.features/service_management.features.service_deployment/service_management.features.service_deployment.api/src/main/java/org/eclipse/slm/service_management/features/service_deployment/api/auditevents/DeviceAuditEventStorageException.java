package org.eclipse.slm.service_management.features.service_deployment.api.auditevents;

/**
 * An event could not be stored and is not stored by another request either (e.g. a database constraint other than
 * the uniqueness of its event id). Answered with HTTP 500; the device has to keep the batch and send it again.
 */
public class DeviceAuditEventStorageException extends RuntimeException {

    public DeviceAuditEventStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
