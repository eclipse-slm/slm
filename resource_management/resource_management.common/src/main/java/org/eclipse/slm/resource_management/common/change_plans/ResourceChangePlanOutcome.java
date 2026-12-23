package org.eclipse.slm.resource_management.common.change_plans;

/** Why the change request of a plan ended without a (complete) execution. */
public enum ResourceChangePlanOutcome {
    /** A person decided against the change. */
    REJECTED,
    /** Taken back before the execution, e.g. by the requester. */
    WITHDRAWN,
    /** Could not be started, failed, or the approval was revoked: says nothing about the change itself. */
    FAILED
}
