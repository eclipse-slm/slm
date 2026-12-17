package org.eclipse.slm.service_management.features.change_requests.api;

public enum ApproverType {
    HUMAN,
    /** Approved by a rule: the risk class (auto approval) or an approval policy, see {@code approverRef}. */
    POLICY
}
