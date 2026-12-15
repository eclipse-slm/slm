package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Limits of the device audit event ingest ({@code service-instances.audit-events.*}). */
@Component
@ConfigurationProperties(prefix = "service-instances.audit-events")
public class DeviceAuditEventProperties {

    /** Maximum number of events per request (more: HTTP 413, the device has to split the batch). */
    private int maxBatchSize = 500;

    /** Maximum size of the details of one event, in bytes of its JSON serialization. */
    private int maxDetailsBytes = 16 * 1024;

    /** Maximum length of action. */
    private int maxActionLength = 128;

    /** Maximum length of source, actor, policy id/version/hash and from/to version. */
    private int maxFieldLength = 255;

    /** Maximum length of summary. */
    private int maxSummaryLength = 4096;

    /** Maximum page size when reading events. */
    private int maxPageSize = 500;

    public int getMaxBatchSize() { return maxBatchSize; }
    public void setMaxBatchSize(int maxBatchSize) { this.maxBatchSize = maxBatchSize; }

    public int getMaxDetailsBytes() { return maxDetailsBytes; }
    public void setMaxDetailsBytes(int maxDetailsBytes) { this.maxDetailsBytes = maxDetailsBytes; }

    public int getMaxActionLength() { return maxActionLength; }
    public void setMaxActionLength(int maxActionLength) { this.maxActionLength = maxActionLength; }

    public int getMaxFieldLength() { return maxFieldLength; }
    public void setMaxFieldLength(int maxFieldLength) { this.maxFieldLength = maxFieldLength; }

    public int getMaxSummaryLength() { return maxSummaryLength; }
    public void setMaxSummaryLength(int maxSummaryLength) { this.maxSummaryLength = maxSummaryLength; }

    public int getMaxPageSize() { return maxPageSize; }
    public void setMaxPageSize(int maxPageSize) { this.maxPageSize = maxPageSize; }
}
