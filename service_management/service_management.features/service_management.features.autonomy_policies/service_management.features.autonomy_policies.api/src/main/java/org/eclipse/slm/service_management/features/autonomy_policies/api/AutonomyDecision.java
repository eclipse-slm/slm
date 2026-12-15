package org.eclipse.slm.service_management.features.autonomy_policies.api;

public enum AutonomyDecision {
    /** The change is within the envelope of the policy and approved automatically. */
    AUTO_APPROVE,
    /** A policy covers the target, but the change is outside the envelope (or autonomy is off): a human decides. */
    REQUIRE_HUMAN,
    /** No approved policy covers the target; the normal approval rules apply. */
    ABSTAIN
}
