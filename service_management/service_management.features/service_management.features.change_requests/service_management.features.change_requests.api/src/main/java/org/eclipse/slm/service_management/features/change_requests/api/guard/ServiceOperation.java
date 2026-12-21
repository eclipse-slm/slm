package org.eclipse.slm.service_management.features.change_requests.api.guard;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;

import java.util.UUID;

/**
 * An operation about to start a job on a resource; {@code serviceInstanceId} is the new one for DEPLOY;
 * {@code serviceOfferingVersionId} the version it deploys or updates to (null if none or not known yet).
 */
public record ServiceOperation(ChangeRequestAction action, UUID resourceId, UUID serviceInstanceId,
                               UUID serviceOfferingVersionId) {

    public ServiceOperation(ChangeRequestAction action, UUID resourceId, UUID serviceInstanceId) {
        this(action, resourceId, serviceInstanceId, null);
    }
}
