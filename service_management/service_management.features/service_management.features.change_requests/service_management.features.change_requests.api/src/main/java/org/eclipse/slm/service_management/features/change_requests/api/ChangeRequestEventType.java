package org.eclipse.slm.service_management.features.change_requests.api;

import org.eclipse.slm.common.messaging.MessageEventType;

public enum ChangeRequestEventType implements MessageEventType {
    CREATED,
    SUBMITTED,
    APPROVAL_GIVEN,
    APPROVED,
    AUTO_APPROVED,
    ESCALATED,
    REJECTED,
    WITHDRAWN,
    EXECUTING,
    JOB_STARTED,
    SUCCEEDED,
    FAILED,
    REVIEW_CONFIRMED,
    REVIEW_REVERTED,
    EMERGENCY_EXECUTED,
    RECORDED,
    /** Something happened to a job of the change request at its gate (waiting for a window, opened, bypassed, ...). */
    JOB_GATE,
    /** The review after an emergency change or an automatic approval is overdue. */
    REVIEW_OVERDUE
}
