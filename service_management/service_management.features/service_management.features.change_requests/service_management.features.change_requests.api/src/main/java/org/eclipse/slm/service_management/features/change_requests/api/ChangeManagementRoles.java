package org.eclipse.slm.service_management.features.change_requests.api;

/** Realm roles used by the change management. */
public final class ChangeManagementRoles {

    /** Marks an identity as an AI agent: may read and propose, never approve, execute or deploy directly. */
    public static final String AGENT = "slm-agent";

    /**
     * Marks devices and edge guards: may submit audit events for instances they can access, never start jobs or
     * approve. Wins over {@link #OPERATOR}.
     */
    public static final String DEVICE = "slm-device";

    /**
     * May start jobs on targets (deploy, update, undeploy, ...). Assigned to users in the user management of
     * Platform Management; agents and per-service-instance clients do not have it.
     */
    public static final String OPERATOR = "slm-operator";

    public static final String ADMIN = "slm-admin";

    /** May approve change requests (default approver role of the seeded risk classes). */
    public static final String APPROVER = "slm-approver";

    private ChangeManagementRoles() {
    }
}
