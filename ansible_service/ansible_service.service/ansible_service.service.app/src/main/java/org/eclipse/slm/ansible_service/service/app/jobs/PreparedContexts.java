package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Contexts resolved by {@link JobService#create} (with the caller's fresh token) for jobs that wait for their
 * execution, handed over to {@link JobRunner#run} exactly once.
 *
 * <p>Contexts contain secrets: they are only held in memory, never persisted, logged or printed, and are removed as
 * soon as the job is taken for execution, rejected or canceled. Jobs waiting at a restart lose their context and are
 * failed by {@link JobRecovery}. The number of contexts is bounded by the job queue
 * ({@code max-queued + parallelism}).
 */
@Component
public class PreparedContexts {

    private final Map<UUID, ResolvedJobContext> contexts = new ConcurrentHashMap<>();

    /** @throws IllegalStateException if a context for the job is already held (the first one is kept) */
    public void put(UUID jobId, ResolvedJobContext context) {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(context, "context");
        if (this.contexts.putIfAbsent(jobId, context) != null) {
            throw new IllegalStateException("Context of job " + jobId + " already prepared");
        }
    }

    /** Removes and returns the job's context; empty if there is none (any more). */
    public Optional<ResolvedJobContext> take(UUID jobId) {
        return Optional.ofNullable(this.contexts.remove(jobId));
    }

    /** Drops the job's context, if any. */
    public void discard(UUID jobId) {
        this.contexts.remove(jobId);
    }

    public int size() {
        return this.contexts.size();
    }

    /** Never prints contexts. */
    @Override
    public String toString() {
        return "PreparedContexts[size=" + size() + "]";
    }
}
