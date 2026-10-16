package org.eclipse.slm.ansible_service.service.app.launcher;

import org.eclipse.slm.ansible_service.service.app.workspace.WorkspaceBundle;

import java.util.Optional;
import java.util.UUID;

/**
 * Runs a job somewhere (local Docker today; Kubernetes or a remote agent later). Implementations must not
 * require a filesystem shared with the ansible_service.
 *
 * <p>Listener callbacks follow the contract documented on {@link JobListener}; handles follow {@link JobHandle}.
 */
public interface JobContainerLauncher {

    void ensureImage(String image);

    JobHandle start(UUID jobId, WorkspaceBundle bundle, ContainerSpec spec, JobListener listener);

    /**
     * Re-attaches to a job after a service restart; events with {@code counter <= lastCounter} are skipped.
     *
     * @return the handle of the job, also if it has already exited (its {@link JobHandle#await()} then returns the
     * exit code immediately); {@link Optional#empty()} only if the job is definitely unknown to the launcher
     * @throws RuntimeException on transient failures (e.g. the launcher backend or agent is unreachable), so callers
     *                          do not mistake an outage for a lost job
     */
    Optional<JobHandle> reattach(UUID jobId, int lastCounter, JobListener listener);
}
