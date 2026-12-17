package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;

import java.util.Optional;

/**
 * Whether the approvals of a change request still hold when it starts, e.g. an automatic approval by a rule whose
 * autonomy was switched off in the meantime. Asked right before the execution starts and whenever a held-back operation
 * of an executing change request starts later ({@link ChangeRequestExecutions#executionOf}). A reason fails the change
 * request before (or instead of) the start; an error counts as a reason (fail closed).
 */
public interface ApprovalValidity {

    /** Why the approvals no longer hold, empty if they do. */
    Optional<String> revokedReason(ChangeRequest changeRequest);
}
