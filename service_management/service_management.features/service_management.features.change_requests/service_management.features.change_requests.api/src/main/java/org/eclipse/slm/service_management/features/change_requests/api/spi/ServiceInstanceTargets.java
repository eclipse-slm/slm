package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.util.Optional;
import java.util.UUID;

/**
 * Resolves the resource and the service offering of a service instance, without access checks of a caller, e.g. to
 * find the autonomy policies covering an instance (scoped by resource or offering) or the policies a device bound to
 * the instance may read. Lets features that do not depend on the service deployment look up an instance.
 */
public interface ServiceInstanceTargets {

    /**
     * @param serviceInstanceId        the instance
     * @param resourceId               resource (or cluster) the instance runs on, null if unknown
     * @param serviceOfferingId        offering the instance was created from
     * @param serviceOfferingVersionId version of the offering currently deployed on the instance
     */
    record ServiceInstanceTarget(UUID serviceInstanceId, UUID resourceId, UUID serviceOfferingId,
                                 UUID serviceOfferingVersionId) {
    }

    /** The instance's resource and offering; empty if the instance does not exist (or the id is null). */
    Optional<ServiceInstanceTarget> resolve(UUID serviceInstanceId);
}
