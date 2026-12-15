package org.eclipse.slm.service_management.features.change_requests.api;

public enum ChangeRequestEventType {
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
    RECORDED
}
