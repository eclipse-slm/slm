package org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances;

/** Kind of subject that is given access to a service instance. */
public enum ServiceInstanceAccessSubjectType {
    /** A user (Keycloak user id or user name); stored as personal subject {@code /users/<id>}. */
    USER,
    /**
     * A Keycloak client with a service account, e.g. an agent or the client of a device
     * ({@code slm-service-<serviceInstanceId>}); stored as personal subject {@code /users/<id of its service account>}.
     */
    CLIENT,
    /** A Keycloak group by its full path, e.g. {@code /userGroups/team-a}. */
    GROUP
}
