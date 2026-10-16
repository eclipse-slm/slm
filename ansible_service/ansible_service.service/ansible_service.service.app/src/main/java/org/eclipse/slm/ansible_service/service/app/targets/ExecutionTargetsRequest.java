package org.eclipse.slm.ansible_service.service.app.targets;

import java.util.Set;
import java.util.UUID;

/** JSON-compatible with ExecutionTargetsRequestDTO of resource management. */
public record ExecutionTargetsRequest(UUID resourceId, String serviceName, Set<String> connectionTypes) {
}
