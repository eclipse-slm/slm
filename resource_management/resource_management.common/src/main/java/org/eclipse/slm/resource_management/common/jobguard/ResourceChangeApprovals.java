package org.eclipse.slm.resource_management.common.jobguard;

import java.util.UUID;

/** Asks the service management for the approval of a planned job by a change request. */
public interface ResourceChangeApprovals {

    /** How far the change request permits its target now. */
    enum Approval {
        /** Not approved, not started, withdrawn, finished, or for another target. */
        NONE,
        /** Approved and being executed. */
        EXECUTING,
        /** Like {@link #EXECUTING}, as an emergency: production windows do not apply. */
        EXECUTING_EMERGENCY
    }

    /**
     * @param targetRef   target the change request has to be for, {@code <type of the plan>:<id>}
     * @param contentHash of the plan now: another one than the approved gives {@link Approval#NONE}
     * @throws RuntimeException if the service management cannot answer (not the same as {@link Approval#NONE})
     */
    Approval approvalOf(UUID changeRequestId, String targetRef, String contentHash);
}
