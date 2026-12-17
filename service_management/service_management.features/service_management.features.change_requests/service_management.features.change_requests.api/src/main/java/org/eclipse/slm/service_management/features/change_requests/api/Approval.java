package org.eclipse.slm.service_management.features.change_requests.api;

import java.time.Instant;

/**
 * A decision on a change request. {@code approverRef} is the user id for HUMAN, the rule for POLICY (e.g.
 * {@code risk-class:0} or {@code policy:<id>@<version>}).
 */
public record Approval(ApproverType approverType, String approverRef, String approverName, ApprovalDecision decision,
                       String comment, Instant decidedAt) {
}
