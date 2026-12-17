package org.eclipse.slm.service_management.features.service_rollouts.api

/** State of a [ServiceRollout]. */
enum class ServiceRolloutState {
    /**
     * Created together with its change request (one for the whole rollout), which is not approved yet. Starts
     * ([PENDING]) when the change request is executed; cancelled if it is rejected or withdrawn.
     */
    PENDING_APPROVAL,

    /** Approved (its change request is executing), not yet picked up by the executor. */
    PENDING,

    /** Targets are started, up to maxParallel at a time. */
    RUNNING,

    /**
     * No new targets are started (running ones are still tracked): paused by a user, after maxFailures failed targets
     * or after a target was rolled back automatically by its post-deployment check. Can be resumed or cancelled.
     */
    PAUSED,

    /** All targets are done and none failed. */
    COMPLETED,

    /** All targets are done and at least one failed. */
    FAILED,

    /**
     * Cancelled by a user, or because its change request failed while executing (e.g. approval expired or revoked):
     * pending targets were skipped, running ones are still tracked until they end.
     */
    CANCELLED;

    val isActive: Boolean
        get() = this == PENDING_APPROVAL || this == PENDING || this == RUNNING || this == PAUSED
}
