package org.eclipse.slm.service_management.features.change_requests.api;

/** What an approved change request does with its target. */
public enum ChangeRequestAction {
    /** Deploy a service offering version on a resource (new service instance). */
    DEPLOY,
    /** Change the version of a service instance. */
    UPDATE,
    /**
     * Go back to a version that already ran on the service instance. Needs no approval for persons (any such version)
     * and agents (only the directly previous one, limited); other targets are approved like an update.
     */
    ROLLBACK,
    /** Remove a service instance. */
    UNDEPLOY,
    /** Change several targets at once (e.g. a fleet rollout), executed by the action handler of its {@code targetRef}. */
    ROLLOUT,
    /**
     * A change a device made on its own to what a service instance runs with (e.g. a parameter), within its local
     * autonomy, or asks the SLM to approve because it is outside of it. Recorded by the SLM from the audit events of
     * the device and always carried out by the device; cannot be requested through the API.
     */
    LOCAL_CHANGE,
    /**
     * Job of the resource management on resources (install or uninstall a capability, create, scale or delete a
     * cluster); {@code targetRef} names its plan.
     */
    RESOURCE_JOB,
    /** Update the firmware of one or more resources; {@code targetRef} names the plan of the resource management. */
    FIRMWARE_UPDATE;

    /** Whether a direct operation (without change request) needs an approved change request under change control. */
    public boolean requiresApproval() {
        return this != ROLLBACK;
    }
}
