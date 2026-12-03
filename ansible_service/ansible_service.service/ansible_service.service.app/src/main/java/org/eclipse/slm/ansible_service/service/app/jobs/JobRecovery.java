package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.app.launcher.JobContainerLauncher;
import org.eclipse.slm.ansible_service.service.app.launcher.JobHandle;
import org.eclipse.slm.ansible_service.service.app.launcher.JobListener;
import org.eclipse.slm.ansible_service.service.app.launcher.RunnerEvent;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles jobs that were active while the service stopped. PENDING/PREPARING jobs lost their in-memory
 * identity and fail (a container they may have left behind is removed); RUNNING jobs are re-attached if their
 * container still exists, otherwise they fail.
 *
 * <p>Only jobs created before this service instance started are considered, so jobs accepted by this instance are
 * never touched. Every job is handled on its own: if handling fails (e.g. Docker or the database is not reachable
 * yet), the job keeps its status and is retried by the next periodic run. Once a run has handled all jobs, later
 * periodic runs do nothing.
 *
 * <p>Status changes are stored atomically with their outbox entry (here and in {@link JobRunner}), so a final job
 * always has its final event in the outbox; final jobs therefore need no re-publishing. Re-attached jobs are monitored
 * on the separate {@code ansibleResumeExecutor}, so they never take execution slots of new jobs.
 */
@Component
public class JobRecovery {

    private static final Logger LOG = LoggerFactory.getLogger(JobRecovery.class);
    private static final List<AnsibleJobStatus> ACTIVE =
            List.of(AnsibleJobStatus.PENDING, AnsibleJobStatus.PREPARING, AnsibleJobStatus.RUNNING);
    private static final JobListener DISCARDING_LISTENER = new JobListener() {
        @Override
        public void onLogLine(String line) {
        }

        @Override
        public void onEvent(RunnerEvent event) {
        }
    };

    private final AnsibleJobRepository jobs;
    private final JobEventRepository events;
    private final OutboxEntryRepository outbox;
    private final JobContainerLauncher launcher;
    private final JobRunner runner;
    private final LogStreamHub hub;
    private final TaskExecutor executor;
    private final TransactionOperations transactions;
    /** Created during context refresh, i.e. before this instance accepts jobs. */
    private final Instant serviceStart = Instant.now();
    /** Jobs already handed to {@link JobRunner#resume}; never re-attached twice. */
    private final Set<UUID> resumed = ConcurrentHashMap.newKeySet();
    private volatile boolean done;

    public JobRecovery(AnsibleJobRepository jobs, JobEventRepository events, OutboxEntryRepository outbox,
                       JobContainerLauncher launcher, JobRunner runner, LogStreamHub hub,
                       @Qualifier("ansibleResumeExecutor") TaskExecutor executor, TransactionOperations transactions) {
        this.jobs = jobs;
        this.events = events;
        this.outbox = outbox;
        this.launcher = launcher;
        this.runner = runner;
        this.hub = hub;
        this.executor = executor;
        this.transactions = transactions;
    }

    /** Never throws: an exception here would abort the application start. */
    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public synchronized void recover() {
        if (this.done) {
            return;
        }
        List<AnsibleJobEntity> active;
        try {
            active = this.jobs.findByStatusIn(ACTIVE);
        } catch (RuntimeException e) {
            LOG.warn("Recovery of jobs failed ({}); retrying later", e.getClass().getSimpleName());
            return;
        }
        var failures = 0;
        for (var job : active) {
            if (job.getCreatedAt() != null && job.getCreatedAt().isAfter(this.serviceStart)
                    || this.resumed.contains(job.getId())) {
                continue;
            }
            try {
                recover(job);
            } catch (RuntimeException e) {
                failures++;
                // never log the exception itself: messages of Docker exceptions can contain sensitive details
                LOG.warn("Recovery of job {} failed ({}); retrying later", job.getId(), e.getClass().getSimpleName());
            }
        }
        this.done = failures == 0;
    }

    private void recover(AnsibleJobEntity job) {
        if (job.getStatus() == AnsibleJobStatus.RUNNING) {
            var handle = this.launcher.reattach(job.getId(), this.events.findMaxCounter(job.getId()),
                    this.runner.resumeListener(job));
            if (handle.isPresent()) {
                resume(job, handle.get());
                return;
            }
        } else {
            removeOrphanedContainer(job);
        }
        var previousStatus = job.getStatus();
        job.setStatus(AnsibleJobStatus.FAILED);
        job.setErrorCode(AnsibleJobErrorCode.SERVICE_RESTARTED);
        job.setErrorMessage("ansible_service restarted while the job was " + previousStatus.name().toLowerCase());
        job.setFinishedAt(Instant.now());
        this.transactions.executeWithoutResult(tx -> {
            this.jobs.save(job);
            this.outbox.save(new OutboxEntryEntity(job.getId(), JobMapper.eventPayload(job), Instant.now()));
        });
        this.hub.complete(job.getId(), AnsibleJobStatus.FAILED.name());
        LOG.info("Job {} failed: service restarted while it was {}", job.getId(), previousStatus);
    }

    private void resume(AnsibleJobEntity job, JobHandle handle) {
        try {
            this.executor.execute(() -> this.runner.resume(job, handle));
        } catch (RuntimeException e) {
            // every handle must be awaited, otherwise container and log follower are never released
            handle.cancel();
            handle.await();
            throw e;
        }
        this.resumed.add(job.getId());
        LOG.info("Re-attached to running job {}", job.getId());
    }

    /**
     * A PENDING/PREPARING job may have started its container just before the service stopped. Its workspace contains
     * the job's secrets, so the container is removed. Failures are only logged: the job fails anyway.
     */
    private void removeOrphanedContainer(AnsibleJobEntity job) {
        Optional<JobHandle> handle;
        try {
            handle = this.launcher.reattach(job.getId(), Integer.MAX_VALUE, DISCARDING_LISTENER);
        } catch (RuntimeException e) {
            LOG.warn("Cannot check job {} for an orphaned container ({})", job.getId(), e.getClass().getSimpleName());
            return;
        }
        if (handle.isEmpty()) {
            return;
        }
        try {
            handle.get().cancel();
        } catch (RuntimeException e) {
            LOG.warn("Cannot stop orphaned container of job {} ({})", job.getId(), e.getClass().getSimpleName());
        }
        try {
            handle.get().await();
            LOG.info("Removed orphaned container of job {}", job.getId());
        } catch (RuntimeException e) {
            LOG.warn("Cannot remove orphaned container of job {} ({})", job.getId(), e.getClass().getSimpleName());
        }
    }
}
