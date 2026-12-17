package org.eclipse.slm.service_management.features.change_requests.api;

/** Review after an automatic approval: a person confirms the change afterwards or reverts it. */
public enum ReviewStatus {
    NOT_REQUIRED,
    PENDING,
    CONFIRMED,
    REVERTED
}
