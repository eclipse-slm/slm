package org.eclipse.slm.service_management.features.service_deployment.api.dependencies;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;

import java.util.UUID;

/**
 * A deployed service instance whose version depends on a service offering.
 *
 * @param serviceInstanceId        the dependent service instance
 * @param resourceId               resource (or cluster) it runs on
 * @param serviceOfferingId        its service offering
 * @param serviceOfferingVersionId its service offering version
 * @param dependency               its dependency on the service offering
 * @param satisfiedByVersion       whether the version asked for satisfies the version range of the dependency, null
 *                                 if no version was asked for
 */
public record OfferingDependent(
        UUID serviceInstanceId,
        UUID resourceId,
        UUID serviceOfferingId,
        UUID serviceOfferingVersionId,
        ServiceOfferingVersionDependency dependency,
        Boolean satisfiedByVersion) {
}
