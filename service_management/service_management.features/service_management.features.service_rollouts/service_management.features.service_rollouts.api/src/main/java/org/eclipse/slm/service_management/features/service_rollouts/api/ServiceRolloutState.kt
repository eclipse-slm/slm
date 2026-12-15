package org.eclipse.slm.service_management.features.service_rollouts.api

/** State of a [ServiceRollout]. */
enum class ServiceRolloutState {
    /** Created, not yet picked up by the executor. */
    PENDING,

    /** Targets are started, up to maxParallel at a time. */
    RUNNING,

    /**
     * No new targets are started (running ones are still tracked): paused by a user, after maxFailures failed targets
     * or because the authorization of the rollout is no longer available. Can be resumed or cancelled.
     */
    PAUSED,

    /** All targets are done and none failed. */
    COMPLETED,

    /** All targets are done and at least one failed. */
    FAILED,

    /** Cancelled: pending targets were skipped, running ones are still tracked until they end. */
    CANCELLED;

    val isActive: Boolean
        get() = this == PENDING || this == RUNNING || this == PAUSED
}
