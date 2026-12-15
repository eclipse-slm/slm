package org.eclipse.slm.service_management.features.service_rollouts.api

/** State of one service instance in a [ServiceRollout]. */
enum class ServiceRolloutTargetState {
    PENDING,

    /** The update / rollback job of the instance runs. */
    RUNNING,

    SUCCEEDED,

    FAILED,

    /** Not changed: already on the target version, nothing to roll back to, blocked by a check or cancelled. */
    SKIPPED;

    val isOpen: Boolean
        get() = this == PENDING || this == RUNNING
}
