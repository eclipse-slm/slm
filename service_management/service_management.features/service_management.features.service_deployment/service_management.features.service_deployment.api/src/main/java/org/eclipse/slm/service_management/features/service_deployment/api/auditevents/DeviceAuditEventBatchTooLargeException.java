package org.eclipse.slm.service_management.features.service_deployment.api.auditevents;

/** The batch has more events or more bytes than allowed; the device has to split it. Answered with HTTP 413. */
public class DeviceAuditEventBatchTooLargeException extends RuntimeException {

    public DeviceAuditEventBatchTooLargeException(String message) {
        super(message);
    }

    public DeviceAuditEventBatchTooLargeException(int batchSize, int maxBatchSize) {
        this("Batch contains " + batchSize + " events, at most " + maxBatchSize + " are allowed per request");
    }
}
