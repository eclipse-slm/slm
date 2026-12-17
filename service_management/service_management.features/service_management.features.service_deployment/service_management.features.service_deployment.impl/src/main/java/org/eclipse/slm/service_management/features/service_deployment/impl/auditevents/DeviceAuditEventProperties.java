package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Limits of the device audit event ingest ({@code service-management.audit-events.*}). */
@Component
@ConfigurationProperties(prefix = "service-management.audit-events")
public class DeviceAuditEventProperties {

    /**
     * Maximum number of events per request (more: HTTP 413, the device has to split the batch). Should not exceed
     * {@link #rateLimitPerMinute}: a batch larger than the rate limit is answered with HTTP 413 as well.
     */
    private int maxBatchSize = 50;

    /** Maximum size of a request: sum of the JSON sizes of its events, in bytes (more: HTTP 413). */
    private long maxRequestBytes = 512L * 1024;

    /** Maximum size of the details (and of the additional fields) of one event, in bytes of their JSON. */
    private int maxDetailsBytes = 4 * 1024;

    /** Maximum length of action. */
    private int maxActionLength = 128;

    /** Maximum length of source, actor, policy id/version/hash and from/to version (columns are VARCHAR(255)). */
    private int maxFieldLength = 255;

    /** Maximum length of summary. */
    private int maxSummaryLength = 1024;

    /** occurredAt may be at most this far in the future (clock skew of the device). */
    private Duration maxFutureSkew = Duration.ofMinutes(5);

    /**
     * occurredAt may be at most this old. Must be at least as long as a device may buffer events while offline,
     * otherwise buffered events are rejected after a long outage.
     */
    private Duration maxAge = Duration.ofDays(30);

    /**
     * Maximum number of stored events per service instance (more: HTTP 507). Every accepted event also becomes an
     * entry of the change log of the instance (and of its AAS), so this bounds what a device can add there.
     */
    private long maxEventsPerInstance = 5_000;

    /** Maximum number of submitted events per service instance and minute (more: HTTP 429); 0 disables the limit. */
    private int rateLimitPerMinute = 60;

    /** Maximum page size when reading events. */
    private int maxPageSize = 500;

    /**
     * Maximum number of PENDING events per run of the job that appends them to the change log (its interval is
     * {@code service-management.audit-events.change-log-retry-interval}, ISO-8601 duration, default PT5M).
     */
    private int changeLogRetryBatchSize = 500;

    public int getMaxBatchSize() { return maxBatchSize; }
    public void setMaxBatchSize(int maxBatchSize) { this.maxBatchSize = maxBatchSize; }

    public long getMaxRequestBytes() { return maxRequestBytes; }
    public void setMaxRequestBytes(long maxRequestBytes) { this.maxRequestBytes = maxRequestBytes; }

    public int getMaxDetailsBytes() { return maxDetailsBytes; }
    public void setMaxDetailsBytes(int maxDetailsBytes) { this.maxDetailsBytes = maxDetailsBytes; }

    public int getMaxActionLength() { return maxActionLength; }
    public void setMaxActionLength(int maxActionLength) { this.maxActionLength = maxActionLength; }

    public int getMaxFieldLength() { return maxFieldLength; }
    public void setMaxFieldLength(int maxFieldLength) { this.maxFieldLength = maxFieldLength; }

    public int getMaxSummaryLength() { return maxSummaryLength; }
    public void setMaxSummaryLength(int maxSummaryLength) { this.maxSummaryLength = maxSummaryLength; }

    public Duration getMaxFutureSkew() { return maxFutureSkew; }
    public void setMaxFutureSkew(Duration maxFutureSkew) { this.maxFutureSkew = maxFutureSkew; }

    public Duration getMaxAge() { return maxAge; }
    public void setMaxAge(Duration maxAge) { this.maxAge = maxAge; }

    public long getMaxEventsPerInstance() { return maxEventsPerInstance; }
    public void setMaxEventsPerInstance(long maxEventsPerInstance) { this.maxEventsPerInstance = maxEventsPerInstance; }

    public int getRateLimitPerMinute() { return rateLimitPerMinute; }
    public void setRateLimitPerMinute(int rateLimitPerMinute) { this.rateLimitPerMinute = rateLimitPerMinute; }

    public int getMaxPageSize() { return maxPageSize; }
    public void setMaxPageSize(int maxPageSize) { this.maxPageSize = maxPageSize; }

    public int getChangeLogRetryBatchSize() { return changeLogRetryBatchSize; }
    public void setChangeLogRetryBatchSize(int changeLogRetryBatchSize) { this.changeLogRetryBatchSize = changeLogRetryBatchSize; }
}
