package org.eclipse.slm.ansible_service.service.app.targets;

import org.eclipse.slm.ansible_service.api.model.VaultSecretRef;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** JSON-compatible with ExecutionTargetsDTO of resource management. */
public record ExecutionTargets(UUID resourceId, UUID capabilityServiceId, Map<String, String> serviceMeta,
                               VaultSecretRef capabilitySecrets, List<ExecutionTargetHost> hosts) {
}
