package org.eclipse.slm.service_management.features.service_deployment.api.auditevents;

/** The service instance has reached the maximum number of stored audit events. Answered with HTTP 507. */
public class DeviceAuditEventStorageLimitException extends RuntimeException {

    public DeviceAuditEventStorageLimitException(long stored, int newEvents, long maxEventsPerInstance) {
        super("The service instance has " + stored + " stored audit events; storing " + newEvents
                + " more would exceed the limit of " + maxEventsPerInstance + " events per service instance");
    }
}
