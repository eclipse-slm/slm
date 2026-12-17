package org.eclipse.slm.service_management.features.service_deployment.api.dependencies;

/** Why a dependency of a service offering version is not fulfilled */
public enum OfferingDependencyViolationReason {
    /** No service instance of the required service offering runs (in the scope of the dependency) */
    MISSING,
    /** Instances of the required service offering run, but none in a version matching the range */
    VERSION_MISMATCH,
    /**
     * Reverse direction: an update or rollback of a service instance would leave a dependent service instance without
     * an instance of the required service offering in a matching version (in the scope of the dependency)
     */
    BREAKS_DEPENDENT
}
