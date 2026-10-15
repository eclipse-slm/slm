package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves Ansible execution targets. Data access is abstracted via {@link Lookups} so that the backing
 * registry (Consul today, RM database later) can be replaced without touching the selection rules.
 *
 * <p>Only single-host capability services are supported: {@code capabilitySecrets} and {@code serviceMeta}
 * are taken from the (first) capability service instance. Multi-host / cluster capabilities are not
 * supported by this endpoint yet; cluster instances are skipped (see {@link ExecutionTargetsSelector}).
 */
@Component
public class ExecutionTargetsResolver {

    /** Capability service secrets engine, see SingleHostCapabilitiesVaultClient.VAULT_SECRETS_ENGINE_NAME. */
    static final String CAPABILITY_SECRETS_ENGINE = "capabilities";

    public interface Lookups {
        /** Address data of the resource, empty if the resource does not exist. */
        Optional<ResourceAddress> resourceAddress(UUID resourceId);

        List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId);

        List<ServiceInstance> serviceInstances(String serviceName);
    }

    public ExecutionTargetsDTO resolve(ExecutionTargetsRequestDTO request, Lookups lookups) {
        validate(request);
        var connectionTypes = request.connectionTypes() == null ? Set.<String>of() : request.connectionTypes();

        if (request.serviceName() == null) {
            var address = lookups.resourceAddress(request.resourceId())
                    .orElseThrow(() -> new ExecutionTargetNotFoundException("Resource '" + request.resourceId() + "' not found"))
                    .preferred()
                    .orElseThrow(() -> new ResourceWithoutAddressException(request.resourceId()));
            var hosts = ExecutionTargetsSelector.forResource(request.resourceId(), address,
                    lookups.remoteAccesses(request.resourceId()), connectionTypes);
            return new ExecutionTargetsDTO(request.resourceId(), null, Map.of(), null, hosts);
        }

        var instances = lookups.serviceInstances(request.serviceName());
        if (instances == null || instances.isEmpty() || instances.get(0).serviceId() == null) {
            throw new ExecutionTargetNotFoundException("Service '" + request.serviceName() + "' not found");
        }
        var first = instances.get(0);
        var hosts = ExecutionTargetsSelector.forServiceInstances(instances, connectionTypes, lookups::remoteAccesses);
        return new ExecutionTargetsDTO(request.resourceId(), first.serviceId(), first.meta(),
                new VaultSecretRefDTO(CAPABILITY_SECRETS_ENGINE, first.serviceId().toString()), hosts);
    }

    private static void validate(ExecutionTargetsRequestDTO request) {
        if (request == null) {
            throw new InvalidExecutionTargetsRequestException("Request body is required");
        }
        if (request.resourceId() == null) {
            throw new InvalidExecutionTargetsRequestException("resourceId is required");
        }
        if (request.serviceName() != null && request.serviceName().isBlank()) {
            throw new InvalidExecutionTargetsRequestException("serviceName must not be blank (omit it to target the resource)");
        }
    }
}
