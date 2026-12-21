package org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances;

/**
 * What a subject may do with a service instance. Each level includes the ones before it.
 */
public enum ServiceInstanceAccessLevel {
    /** See the instance, its details, history and change log. */
    READ,
    /** Also run operations: update, roll back, undeploy (jobs) and propose change requests for it. */
    OPERATE,
    /** Everything, also change its groups and decide who else may access it. */
    OWNER
}
