package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.util.UUID;

/**
 * Outcome of starting a change request: the service instance and the job, if already known. {@code completesLater}:
 * the handler reports the end itself through {@link ChangeRequestCompletion} (e.g. a rollout); otherwise the end of
 * the service job completes the change request.
 */
public record ExecutionResult(UUID serviceInstanceId, String jobId, boolean completesLater) {

    public ExecutionResult(UUID serviceInstanceId, String jobId) {
        this(serviceInstanceId, jobId, false);
    }
}
