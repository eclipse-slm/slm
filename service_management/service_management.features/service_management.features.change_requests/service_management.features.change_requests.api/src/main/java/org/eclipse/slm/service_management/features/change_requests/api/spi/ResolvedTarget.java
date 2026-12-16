package org.eclipse.slm.service_management.features.change_requests.api.spi;

import java.util.List;
import java.util.UUID;

/**
 * The target of a change request as resolved by its {@link ChangeRequestActionHandler}: the single resource / service
 * instance (if any), all affected resources and instances (access checks, notifications, change control during the
 * execution) and the versions involved.
 */
public record ResolvedTarget(
        UUID targetResourceId,
        UUID targetServiceInstanceId,
        String targetRef,
        List<UUID> affectedResourceIds,
        List<UUID> affectedServiceInstanceIds,
        UUID serviceOfferingId,
        UUID deploymentCapabilityServiceId,
        UUID fromVersionId,
        UUID toVersionId
) {
}
