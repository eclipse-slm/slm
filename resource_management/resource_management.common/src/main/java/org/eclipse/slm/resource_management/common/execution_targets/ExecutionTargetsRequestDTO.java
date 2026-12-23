package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * @param targets         the resources whose hosts are returned, in request order (at least one; no null entries or
 *                        duplicates). Each must be accessible for the caller and must yield a host for the requested
 *                        connection types.
 * @param serviceName     optional capability service: its (non-cluster) instances are hosts as well, and capability
 *                        secrets are only returned if exactly one resource is requested
 * @param connectionTypes requested connection types
 */
public record ExecutionTargetsRequestDTO(List<ExecutionTargetResourceDTO> targets, String serviceName,
                                         Set<String> connectionTypes) {

    /** Request for a single resource without extra groups. */
    public static ExecutionTargetsRequestDTO ofResource(UUID resourceId, String serviceName,
                                                        Set<String> connectionTypes) {
        return new ExecutionTargetsRequestDTO(List.of(new ExecutionTargetResourceDTO(resourceId)), serviceName,
                connectionTypes);
    }
}
