package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.List;
import java.util.UUID;

/**
 * One resource of an {@link ExecutionTargetsRequestDTO}.
 *
 * @param resourceId resource whose host is a target
 * @param groups     optional extra inventory groups the caller wants for the host(s) of this resource; they are added
 *                   to the groups of the resulting {@link ExecutionTargetHostDTO}s
 */
public record ExecutionTargetResourceDTO(UUID resourceId, List<String> groups) {

    public ExecutionTargetResourceDTO(UUID resourceId) {
        this(resourceId, null);
    }
}
