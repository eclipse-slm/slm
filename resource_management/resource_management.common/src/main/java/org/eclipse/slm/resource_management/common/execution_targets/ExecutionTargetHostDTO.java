package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.List;
import java.util.UUID;

public record ExecutionTargetHostDTO(
        String name,
        UUID resourceId,
        List<String> groups,
        String connectionType,
        Integer port,
        String username,
        UUID credentialId,
        boolean local
) {
}
