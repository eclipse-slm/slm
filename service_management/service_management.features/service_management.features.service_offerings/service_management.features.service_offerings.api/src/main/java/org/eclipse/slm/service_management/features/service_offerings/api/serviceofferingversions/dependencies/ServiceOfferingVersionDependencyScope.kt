package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies

enum class ServiceOfferingVersionDependencyScope {
    /** The required service instance has to run on the resource (or cluster) the dependent instance is deployed to. */
    SAME_RESOURCE,

    /** The required service instance can run anywhere, among the service instances the user can access. */
    ANY
}
