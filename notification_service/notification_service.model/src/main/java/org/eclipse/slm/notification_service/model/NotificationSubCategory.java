package org.eclipse.slm.notification_service.model;

public enum NotificationSubCategory {
    RESOURCE,
    CLUSTER,
    SERVICE,
    JOB,
    CAPABILITY,
    DISCOVERY,
    FIRMWARE_UPDATE,
    /** An AI agent executed a change on behalf of the user. */
    AGENT_ACTION,
    /** An AI agent waits for the approval of a human. */
    APPROVAL,
    AUTONOMY,
    CHANGE_REQUEST,
    /** A service job that waited for the production window of its resource started or ended without starting. */
    PRODUCTION_WINDOW,
}
