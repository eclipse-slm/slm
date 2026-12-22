package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Appends device audit events that are still PENDING (change log unavailable or append failed) to the change log,
 * and records the change requests that are still missing.
 */
@Component
public class DeviceAuditEventChangeLogRetryJob {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceAuditEventChangeLogRetryJob.class);

    private final DeviceAuditEventHandler handler;

    public DeviceAuditEventChangeLogRetryJob(DeviceAuditEventHandler handler) {
        this.handler = handler;
    }

    @Scheduled(fixedDelayString = "${service-management.audit-events.change-log-retry-interval:PT5M}",
            initialDelayString = "${service-management.audit-events.change-log-retry-interval:PT5M}")
    public void retryPending() {
        try {
            this.handler.appendPendingToChangeLog();
        } catch (RuntimeException e) {
            LOG.warn("Appending pending device audit events to the change log failed: {}", e.toString());
        }
        try {
            this.handler.recordPendingChangeRequests();
        } catch (RuntimeException e) {
            LOG.warn("Recording pending change requests of device changes failed: {}", e.toString());
        }
    }
}
