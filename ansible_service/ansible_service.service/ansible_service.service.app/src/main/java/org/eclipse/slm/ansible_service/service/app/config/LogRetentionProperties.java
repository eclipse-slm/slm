package org.eclipse.slm.ansible_service.service.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.convert.DurationStyle;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

/**
 * Retention of job logs ({@code ansible-service.jobs.log-retention.*}). Jobs are never deleted: only the log of a
 * finished job (its log chunks and the output of its events) is removed once the job finished longer than
 * {@code maxAge} ago. The job keeps a marker ({@code logsPurgedAt}) so clients can tell a removed log from an empty one.
 *
 * @param maxAge      age (since the job finished) after which the log is removed; plain numbers are days
 *                    (e.g. {@code 90}, {@code 90d}, {@code PT12H}). {@code 0}, a negative value or an empty value
 *                    disables the cleanup.
 * @param cleanupCron cron expression of the cleanup run (read by the scheduler, see
 *                    {@link org.eclipse.slm.ansible_service.service.app.jobs.JobLogRetention}); {@code -} disables it
 * @param jobBatchSize number of jobs whose logs are removed together
 * @param rowBatchSize number of rows (log chunks, events) deleted or updated per statement and transaction, which
 *                    keeps locks short
 */
@ConfigurationProperties(prefix = "ansible-service.jobs.log-retention")
public record LogRetentionProperties(
        @DefaultValue("90d") String maxAge,
        @DefaultValue(LogRetentionProperties.DEFAULT_CLEANUP_CRON) String cleanupCron,
        @DefaultValue("100") int jobBatchSize,
        @DefaultValue("1000") int rowBatchSize
) {
    /** Nightly at 03:45 (the outbox cleanup runs at 03:30). */
    public static final String DEFAULT_CLEANUP_CRON = "0 45 3 * * *";

    @ConstructorBinding
    public LogRetentionProperties {
        // fail fast on invalid values
        parse(maxAge);
        if (jobBatchSize <= 0) {
            throw new IllegalArgumentException("ansible-service.jobs.log-retention.job-batch-size must be > 0");
        }
        if (rowBatchSize <= 0) {
            throw new IllegalArgumentException("ansible-service.jobs.log-retention.row-batch-size must be > 0");
        }
    }

    /** Convenience constructor with a {@link Duration} max-age ({@code null} disables the cleanup). */
    public LogRetentionProperties(Duration maxAge, String cleanupCron, int jobBatchSize, int rowBatchSize) {
        this(maxAge == null ? "" : maxAge.toString(), cleanupCron, jobBatchSize, rowBatchSize);
    }

    /** {@code maxAge} as duration; {@code null} if not set. */
    public Duration maxAgeDuration() {
        return parse(this.maxAge);
    }

    /** Whether logs are removed at all ({@code maxAge} set and positive). */
    public boolean enabled() {
        var duration = maxAgeDuration();
        return duration != null && !duration.isZero() && !duration.isNegative();
    }

    private static Duration parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return DurationStyle.detectAndParse(value.trim(), ChronoUnit.DAYS);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("ansible-service.jobs.log-retention.max-age is not a valid duration "
                    + "(e.g. 90, 90d, 12h, P90D)");
        }
    }
}
