package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ExecutionTargetsDTO(
        UUID resourceId,
        UUID capabilityServiceId,
        Map<String, String> serviceMeta,
        VaultSecretRefDTO capabilitySecrets,
        List<ExecutionTargetHostDTO> hosts
) {
}
