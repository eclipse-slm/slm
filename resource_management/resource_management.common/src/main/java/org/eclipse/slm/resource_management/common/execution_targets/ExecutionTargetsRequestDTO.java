package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * @param resourceId            primary resource
 * @param additionalResourceIds optional further resources (e.g. cluster members); their hosts are returned after the
 *                              hosts of the primary resource. Each must be accessible for the caller and must yield
 *                              a host for the requested connection types. Capability secrets are never resolved for
 *                              such multi-host requests.
 */
public record ExecutionTargetsRequestDTO(UUID resourceId, String serviceName, Set<String> connectionTypes,
                                         List<UUID> additionalResourceIds) {

    public ExecutionTargetsRequestDTO(UUID resourceId, String serviceName, Set<String> connectionTypes) {
        this(resourceId, serviceName, connectionTypes, null);
    }
}
