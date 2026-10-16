package org.eclipse.slm.ansible_service.service.app.launcher;

import org.eclipse.slm.ansible_service.service.app.workspace.WorkspaceBundle;

import java.util.Optional;
import java.util.UUID;

/**
 * Runs a job somewhere (local Docker today; Kubernetes or a remote agent later). Implementations must not
 * require a filesystem shared with the ansible_service.
 */
public interface JobContainerLauncher {

    void ensureImage(String image);

    JobHandle start(UUID jobId, WorkspaceBundle bundle, ContainerSpec spec, JobListener listener);

    /** Re-attaches to a still running job after a service restart; events with counter <= lastCounter are skipped. */
    Optional<JobHandle> reattach(UUID jobId, int lastCounter, JobListener listener);
}
