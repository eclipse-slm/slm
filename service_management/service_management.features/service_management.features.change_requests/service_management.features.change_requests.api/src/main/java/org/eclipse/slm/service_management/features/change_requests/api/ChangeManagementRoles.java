package org.eclipse.slm.service_management.features.change_requests.api;

/** Realm roles used by the change management. */
public final class ChangeManagementRoles {

    /** Marks an identity as an AI agent: may read and propose, never approve, execute or deploy directly. */
    public static final String AGENT = "slm-agent";

    /**
     * May start jobs on targets (deploy, update, undeploy, ...). A default role of the realm, so every person has it;
     * agents and per-service-instance clients do not.
     */
    public static final String OPERATOR = "slm-operator";

    public static final String ADMIN = "slm-admin";

    /** May approve change requests (default approver role of the seeded risk classes). */
    public static final String APPROVER = "slm-approver";

    private ChangeManagementRoles() {
    }
}
