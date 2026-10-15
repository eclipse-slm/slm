package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.Set;
import java.util.UUID;

public record ExecutionTargetsRequestDTO(UUID resourceId, String serviceName, Set<String> connectionTypes) {
}
