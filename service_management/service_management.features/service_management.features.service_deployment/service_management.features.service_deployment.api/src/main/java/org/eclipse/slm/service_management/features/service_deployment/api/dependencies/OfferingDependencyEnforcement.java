package org.eclipse.slm.service_management.features.service_deployment.api.dependencies;

/**
 * What happens if a dependency of a service offering version is not fulfilled when one of its service instances is
 * deployed (property {@code service-management.offering-dependencies.enforcement}).
 */
public enum OfferingDependencyEnforcement {
    /** Logs a warning and deploys anyway */
    WARN,
    /** Rejects the deployment (HTTP 409) */
    ENFORCE
}
