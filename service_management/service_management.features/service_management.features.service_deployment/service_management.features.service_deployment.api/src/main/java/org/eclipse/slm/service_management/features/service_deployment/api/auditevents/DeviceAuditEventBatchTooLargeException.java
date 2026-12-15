package org.eclipse.slm.service_management.features.service_deployment.api.auditevents;

/** The batch has more events than allowed; the device has to split it. Answered with HTTP 413. */
public class DeviceAuditEventBatchTooLargeException extends RuntimeException {

    private final int maxBatchSize;

    public DeviceAuditEventBatchTooLargeException(int batchSize, int maxBatchSize) {
        super("Batch contains " + batchSize + " events, at most " + maxBatchSize + " are allowed per request");
        this.maxBatchSize = maxBatchSize;
    }

    public int getMaxBatchSize() {
        return maxBatchSize;
    }
}
