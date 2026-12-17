package org.eclipse.slm.service_management.features.change_requests.api;

import java.util.Set;

/**
 * States of a change request. Transitions: DRAFT -> SUBMITTED | WITHDRAWN; SUBMITTED -> APPROVED | REJECTED |
 * WITHDRAWN; APPROVED -> EXECUTING | WITHDRAWN; EXECUTING -> SUCCEEDED | FAILED.
 */
public enum ChangeRequestState {
    DRAFT,
    SUBMITTED,
    APPROVED,
    REJECTED,
    WITHDRAWN,
    EXECUTING,
    SUCCEEDED,
    FAILED;

    public boolean isFinal() {
        return this == REJECTED || this == WITHDRAWN || this == SUCCEEDED || this == FAILED;
    }

    public boolean canTransitionTo(ChangeRequestState next) {
        return switch (this) {
            case DRAFT -> Set.of(SUBMITTED, WITHDRAWN).contains(next);
            case SUBMITTED -> Set.of(APPROVED, REJECTED, WITHDRAWN).contains(next);
            case APPROVED -> Set.of(EXECUTING, WITHDRAWN).contains(next);
            case EXECUTING -> Set.of(SUCCEEDED, FAILED).contains(next);
            default -> false;
        };
    }
}
