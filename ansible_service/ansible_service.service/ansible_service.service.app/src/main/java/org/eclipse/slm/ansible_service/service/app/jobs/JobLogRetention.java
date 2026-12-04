package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.app.config.LogRetentionProperties;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.JobEventRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.JobLogChunkRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Log retention: removes the log of jobs that finished longer than {@code ansible-service.jobs.log-retention.max-age}
 * ago. Jobs are never deleted; their status, timestamps, resources, metadata, recap and events stay for the job
 * history. Removed are the log chunks and the output ({@code stdout}) of the events, which together hold the log text
 * and almost all of the storage. The job is marked with {@code logsPurgedAt} and the retention that applied, so the
 * API and the UI can tell that the log was removed by the cleanup.
 *
 * <p>Works in small batches, each statement in its own short transaction (no long locks on the log tables): a batch
 * of jobs is selected, their log chunks are deleted and their event output is cleared in batches of rows, then the
 * jobs are marked. A run that is interrupted (e.g. by a restart) leaves jobs unmarked and continues with them in the
 * next run.
 */
@Component
public class JobLogRetention {

    private static final Logger LOG = LoggerFactory.getLogger(JobLogRetention.class);

    static final List<AnsibleJobStatus> FINAL_STATUSES = Arrays.stream(AnsibleJobStatus.values())
            .filter(AnsibleJobStatus::isFinal).toList();

    private final AnsibleJobRepository jobs;
    private final JobLogChunkRepository logs;
    private final JobEventRepository events;
    private final LogRetentionProperties properties;
    private final Clock clock;

    @Autowired
    public JobLogRetention(AnsibleJobRepository jobs, JobLogChunkRepository logs, JobEventRepository events,
                           LogRetentionProperties properties) {
        this(jobs, logs, events, properties, Clock.systemUTC());
    }

    /** With an explicit clock (tests). */
    public JobLogRetention(AnsibleJobRepository jobs, JobLogChunkRepository logs, JobEventRepository events,
                           LogRetentionProperties properties, Clock clock) {
        this.jobs = jobs;
        this.logs = logs;
        this.events = events;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(cron = "${ansible-service.jobs.log-retention.cleanup-cron:" + LogRetentionProperties.DEFAULT_CLEANUP_CRON + "}")
    public void scheduledCleanup() {
        try {
            purgeExpiredLogs();
        } catch (RuntimeException e) {
            // only the class name: messages may contain SQL with job data
            LOG.warn("Job log retention cleanup failed ({}), retrying with the next run", e.getClass().getSimpleName());
        }
    }

    /**
     * Removes the logs of all jobs that are due and returns the number of jobs whose log was removed. Does nothing if
     * the retention is disabled.
     */
    public int purgeExpiredLogs() {
        if (!this.properties.enabled()) {
            return 0;
        }
        var now = this.clock.instant();
        var maxAge = this.properties.maxAgeDuration();
        var threshold = now.minus(maxAge);
        var retentionDays = maxAge.toDays();
        var purged = 0;
        while (true) {
            var jobIds = this.jobs.findJobIdsWithExpiredLogs(FINAL_STATUSES, threshold,
                    PageRequest.of(0, this.properties.jobBatchSize()));
            if (jobIds.isEmpty()) {
                break;
            }
            var chunks = deleteLogChunks(jobIds);
            var outputs = clearEventOutput(jobIds);
            var marked = this.jobs.markLogsPurged(jobIds, now, retentionDays);
            LOG.debug("Removed logs of {} jobs ({} log chunks, output of {} events)", marked, chunks, outputs);
            if (marked == 0) {
                // nothing marked (should not happen): stop instead of selecting the same jobs forever
                break;
            }
            purged += marked;
        }
        if (purged > 0) {
            LOG.info("Job log retention: removed the logs of {} jobs finished before {}", purged, threshold);
        }
        return purged;
    }

    private long deleteLogChunks(List<UUID> jobIds) {
        long total = 0;
        List<Long> ids;
        while (!(ids = this.logs.findIdsByJobIdIn(jobIds, rowPage())).isEmpty()) {
            total += this.logs.deleteByIdIn(ids);
        }
        return total;
    }

    private long clearEventOutput(List<UUID> jobIds) {
        long total = 0;
        List<Long> ids;
        while (!(ids = this.events.findIdsWithStdoutByJobIdIn(jobIds, rowPage())).isEmpty()) {
            total += this.events.clearStdoutByIdIn(ids);
        }
        return total;
    }

    private PageRequest rowPage() {
        return PageRequest.of(0, this.properties.rowBatchSize());
    }
}
