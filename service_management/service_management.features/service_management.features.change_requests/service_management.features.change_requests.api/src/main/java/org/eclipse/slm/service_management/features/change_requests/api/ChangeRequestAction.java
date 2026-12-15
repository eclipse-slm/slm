package org.eclipse.slm.service_management.features.change_requests.api;

/** What an approved change request does with its target. */
public enum ChangeRequestAction {
    /** Deploy a service offering version on a resource (new service instance). */
    DEPLOY,
    /** Change the version of a service instance. */
    UPDATE,
    /** Go back to an earlier version of a service instance. Rollbacks need no approval, they are only recorded. */
    ROLLBACK,
    /** Remove a service instance. */
    UNDEPLOY;

    /** Whether the action needs an approved change request on targets under change control. */
    public boolean requiresApproval() {
        return this != ROLLBACK;
    }
}
