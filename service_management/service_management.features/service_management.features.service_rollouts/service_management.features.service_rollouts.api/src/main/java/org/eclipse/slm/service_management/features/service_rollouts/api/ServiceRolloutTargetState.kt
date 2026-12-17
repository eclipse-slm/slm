package org.eclipse.slm.service_management.features.service_rollouts.api

/**
 * State of one service instance in a [ServiceRollout]. Open states ([isOpen]) count towards maxParallel and keep the
 * rollout from ending; further open states (e.g. waiting for a gate of the target before its job starts) can be added
 * without changing the executor's completion logic.
 */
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
