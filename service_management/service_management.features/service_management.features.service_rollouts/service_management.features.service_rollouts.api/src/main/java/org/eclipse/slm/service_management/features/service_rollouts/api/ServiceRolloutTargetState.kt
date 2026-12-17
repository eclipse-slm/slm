package org.eclipse.slm.service_management.features.service_rollouts.api

/**
 * State of one service instance in a [ServiceRollout]. Open states ([isOpen]) keep the rollout from ending; started
 * ones ([isStarted]: running or waiting for the production window) count towards maxParallel.
 */
enum class ServiceRolloutTargetState {
    PENDING,

    /** The update / rollback job of the instance runs. */
    RUNNING,

    /**
     * The update / rollback waits for the production window of the instance's resource (gated job, see
     * [ServiceRolloutTarget.gatedJobId]); it runs once the window opens, or fails if it does not start.
     */
    WAITING,

    SUCCEEDED,

    FAILED,

    /** Not changed: already on the target version, nothing to roll back to, blocked by a check or cancelled. */
    SKIPPED;

    val isOpen: Boolean
        get() = this == PENDING || this == RUNNING || this == WAITING

    /** Started and not done: running, or waiting for the production window (counts towards maxParallel). */
    val isStarted: Boolean
        get() = this == RUNNING || this == WAITING
}
