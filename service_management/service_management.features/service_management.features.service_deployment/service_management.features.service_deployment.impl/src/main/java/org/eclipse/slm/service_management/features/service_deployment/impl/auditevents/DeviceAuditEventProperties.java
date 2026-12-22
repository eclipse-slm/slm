package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;

/** Limits of the device audit event ingest ({@code service-management.audit-events.*}). */
@Component
@ConfigurationProperties(prefix = "service-management.audit-events")
public class DeviceAuditEventProperties implements InitializingBean {

    /** Width of the VARCHAR columns of action, source, actor, policy id/version/hash and from/to version. */
    public static final int VARCHAR_COLUMN_LENGTH = 255;

    /** Characters that always fit into the TEXT column of summary (65535 bytes, up to 4 bytes per character). */
    public static final int SUMMARY_COLUMN_CHARACTERS = 65535 / 4;

    /**
     * Maximum number of events per request (more: HTTP 413, the device has to split the batch). Should not exceed
     * {@link #rateLimitPerMinute}: a batch larger than the rate limit is answered with HTTP 413 as well.
     */
    private int maxBatchSize = 50;

    /** Maximum size of a request body in bytes, checked before it is parsed (more: HTTP 413). */
    private int maxRequestBytes = 512 * 1024;

    /** Maximum size of the details (and of the additional fields) of one event, in bytes of their JSON. */
    private int maxDetailsBytes = 4 * 1024;

    /** Maximum length of action. */
    private int maxActionLength = 128;

    /**
     * Maximum length of source, actor, policy id/version/hash and from/to version (columns are VARCHAR(255); a larger
     * value fails the start).
     */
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
     * entry of the change log of the instance (and of its AAS), so this bounds what a device can add there. Events
     * are deleted with the retention of the change log ({@link DeviceAuditEventRetentionJob}).
     */
    private long maxEventsPerInstance = 5_000;

    /** Maximum number of submitted events per service instance and minute, valid or not (more: HTTP 429); 0 disables the limit. */
    private int rateLimitPerMinute = 60;

    /**
     * Attempts to append an event to the change log (the one at ingest included); after the last one the event is
     * FAILED (dead letter) and not retried automatically.
     */
    private int changeLogMaxAttempts = 10;

    /** Wait before the retry after the first failed append; doubled after every further failure. */
    private Duration changeLogRetryBackoff = Duration.ofMinutes(5);

    /** Upper bound of the wait between two retries. */
    private Duration changeLogRetryMaxBackoff = Duration.ofHours(6);

    /** Maximum page size when reading events. */
    private int maxPageSize = 500;

    /**
     * Maximum number of PENDING events per run of the job that appends them to the change log (its interval is
     * {@code service-management.audit-events.change-log-retry-interval}, ISO-8601 duration, default PT5M).
     */
    private int changeLogRetryBatchSize = 500;

    /**
     * Fails the start if a limit does not fit the database: a longer value would fail its INSERT, which must not
     * happen after the validation accepted the event.
     */
    @Override
    public void afterPropertiesSet() {
        var errors = new ArrayList<String>();
        if (maxFieldLength < 1 || maxFieldLength > VARCHAR_COLUMN_LENGTH) {
            errors.add("max-field-length must be between 1 and " + VARCHAR_COLUMN_LENGTH + " (column width), is "
                    + maxFieldLength);
        }
        if (maxActionLength < 1 || maxActionLength > VARCHAR_COLUMN_LENGTH) {
            errors.add("max-action-length must be between 1 and " + VARCHAR_COLUMN_LENGTH + " (column width), is "
                    + maxActionLength);
        }
        if (maxSummaryLength < 1 || maxSummaryLength > SUMMARY_COLUMN_CHARACTERS) {
            errors.add("max-summary-length must be between 1 and " + SUMMARY_COLUMN_CHARACTERS + " (column width), is "
                    + maxSummaryLength);
        }
        if (maxBatchSize < 1) {
            errors.add("max-batch-size must be at least 1, is " + maxBatchSize);
        }
        if (maxRequestBytes < 1 || maxRequestBytes == Integer.MAX_VALUE) {
            errors.add("max-request-bytes must be between 1 and " + (Integer.MAX_VALUE - 1) + ", is " + maxRequestBytes);
        }
        if (maxPageSize < 1) {
            errors.add("max-page-size must be at least 1, is " + maxPageSize);
        }
        if (changeLogMaxAttempts < 1) {
            errors.add("change-log-max-attempts must be at least 1, is " + changeLogMaxAttempts);
        }
        if (changeLogRetryBackoff.isNegative() || changeLogRetryMaxBackoff.compareTo(changeLogRetryBackoff) < 0) {
            errors.add("change-log-retry-backoff must not be negative and at most change-log-retry-max-backoff");
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException("Invalid configuration service-management.audit-events: "
                    + String.join("; ", errors));
        }
    }

    public int getMaxBatchSize() { return maxBatchSize; }
    public void setMaxBatchSize(int maxBatchSize) { this.maxBatchSize = maxBatchSize; }

    public int getMaxRequestBytes() { return maxRequestBytes; }
    public void setMaxRequestBytes(int maxRequestBytes) { this.maxRequestBytes = maxRequestBytes; }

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

    public int getChangeLogMaxAttempts() { return changeLogMaxAttempts; }
    public void setChangeLogMaxAttempts(int changeLogMaxAttempts) { this.changeLogMaxAttempts = changeLogMaxAttempts; }

    public Duration getChangeLogRetryBackoff() { return changeLogRetryBackoff; }
    public void setChangeLogRetryBackoff(Duration changeLogRetryBackoff) { this.changeLogRetryBackoff = changeLogRetryBackoff; }

    public Duration getChangeLogRetryMaxBackoff() { return changeLogRetryMaxBackoff; }
    public void setChangeLogRetryMaxBackoff(Duration changeLogRetryMaxBackoff) { this.changeLogRetryMaxBackoff = changeLogRetryMaxBackoff; }

    public int getChangeLogRetryBatchSize() { return changeLogRetryBatchSize; }
    public void setChangeLogRetryBatchSize(int changeLogRetryBatchSize) { this.changeLogRetryBatchSize = changeLogRetryBatchSize; }
}
