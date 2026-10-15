package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves Ansible execution targets. Data access is abstracted via {@link Lookups} so that the backing
 * registry (Consul today, RM database later) can be replaced without touching the selection rules.
 */
public class ExecutionTargetsResolver {

    /** Capability service secrets engine, see SingleHostCapabilitiesVaultClient.VAULT_SECRETS_ENGINE_NAME. */
    static final String CAPABILITY_SECRETS_ENGINE = "capabilities";

    public interface Lookups {
        Optional<String> resourceAddress(UUID resourceId);

        List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId);

        List<ServiceInstance> serviceInstances(String serviceName);
    }

    public static class TargetNotFoundException extends RuntimeException {
        public TargetNotFoundException(String message) {
            super(message);
        }
    }

    public ExecutionTargetsDTO resolve(ExecutionTargetsRequestDTO request, Lookups lookups) {
        var connectionTypes = request.connectionTypes() == null ? java.util.Set.<String>of() : request.connectionTypes();

        if (request.serviceName() == null || request.serviceName().isBlank()) {
            var address = lookups.resourceAddress(request.resourceId())
                    .orElseThrow(() -> new TargetNotFoundException("Resource '" + request.resourceId() + "' not found"));
            var hosts = ExecutionTargetsSelector.forResource(request.resourceId(), address,
                    lookups.remoteAccesses(request.resourceId()), connectionTypes);
            return new ExecutionTargetsDTO(request.resourceId(), null, Map.of(), null, hosts);
        }

        var instances = lookups.serviceInstances(request.serviceName());
        if (instances.isEmpty()) {
            throw new TargetNotFoundException("Service '" + request.serviceName() + "' not found");
        }
        var first = instances.get(0);
        var hosts = ExecutionTargetsSelector.forServiceInstances(instances, connectionTypes, lookups::remoteAccesses);
        return new ExecutionTargetsDTO(request.resourceId(), first.serviceId(), first.meta(),
                new VaultSecretRefDTO(CAPABILITY_SECRETS_ENGINE, first.serviceId().toString()), hosts);
    }
}
