package org.eclipse.slm.service_management.features.service_deployment.api.dependencies;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;

import java.util.List;
import java.util.UUID;

/**
 * A dependency of a service offering version that is not fulfilled.
 *
 * @param serviceOfferingVersionId version whose dependency is violated (for
 *                                 {@link OfferingDependencyViolationReason#BREAKS_DEPENDENT} the version of the
 *                                 dependent instance, null if the user can not access the
 *                                 dependent instance)
 * @param dependency               the violated dependency (null for a dependent instance the user can not access)
 * @param reason                   why it is violated
 * @param foundVersions            versions of the running instances of the required offering that do not match the
 *                                 range (empty for {@link OfferingDependencyViolationReason#MISSING}, the target
 *                                 version of the update / rollback for
 *                                 {@link OfferingDependencyViolationReason#BREAKS_DEPENDENT})
 * @param message                  human-readable description
 */
public record OfferingDependencyViolation(
        UUID serviceOfferingVersionId,
        ServiceOfferingVersionDependency dependency,
        OfferingDependencyViolationReason reason,
        List<String> foundVersions,
        String message) {
}
