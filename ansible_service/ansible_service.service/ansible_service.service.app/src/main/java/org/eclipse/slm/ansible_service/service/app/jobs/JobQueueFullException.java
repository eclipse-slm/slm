package org.eclipse.slm.ansible_service.service.app.jobs;

import java.util.UUID;

/**
 * A job was not accepted because all execution slots are busy and the queue of waiting jobs is full
 * ({@code ansible-service.jobs.max-queued}); mapped to HTTP 503. The job has been stored as FAILED with
 * {@code DEPENDENCY_UNAVAILABLE}, so its creation and failure are visible to event consumers.
 */
public class JobQueueFullException extends RuntimeException {

    private final UUID jobId;

    /** @param jobId the job stored as FAILED, or {@code null} if nothing has been stored */
    public JobQueueFullException(UUID jobId) {
        super("Job queue full");
        this.jobId = jobId;
    }

    /** The job stored as FAILED; {@code null} if the job was rejected before it was stored. */
    public UUID getJobId() {
        return jobId;
    }
}
