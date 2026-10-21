package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves Ansible execution targets. Data access is abstracted via {@link Lookups} so that the backing
 * registry (Consul today, RM database later) can be replaced without touching the selection rules.
 *
 * <p>{@code capabilitySecrets} and {@code serviceMeta} are taken from the (first) capability service instance.
 * Capability secrets are only returned for single-host requests; with {@code additionalResourceIds}, several
 * service instances or a cluster service they are omitted ({@code null}), only host connection data is returned.
 * Cluster service instances themselves are never hosts (see {@link ExecutionTargetsSelector}). Hosts of additional
 * resources follow the hosts of the primary resource. All lookups run with the caller's identity, so the caller
 * must be allowed on every resource.
 */
@Component
public class ExecutionTargetsResolver {

    /** Capability service secrets engine, see SingleHostCapabilitiesVaultClient.VAULT_SECRETS_ENGINE_NAME. */
    static final String CAPABILITY_SECRETS_ENGINE = "capabilities";

    /** Hard upper bound of {@code additionalResourceIds}; the ansible service enforces its own (lower) limit. */
    static final int MAX_ADDITIONAL_RESOURCES = 200;

    public interface Lookups {
        /** Address data of the resource, empty if the resource does not exist. */
        Optional<ResourceAddress> resourceAddress(UUID resourceId);

        List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId);

        List<ServiceInstance> serviceInstances(String serviceName);
    }

    public ExecutionTargetsDTO resolve(ExecutionTargetsRequestDTO request, Lookups lookups) {
        validate(request);
        var connectionTypes = request.connectionTypes() == null ? Set.<String>of() : request.connectionTypes();
        var additional = additionalIds(request);
        var multiTarget = !additional.isEmpty();

        List<ExecutionTargetHostDTO> hosts = new ArrayList<>();
        if (request.serviceName() == null) {
            hosts.addAll(resourceHosts(request.resourceId(), lookups, connectionTypes));
            for (var id : additional) {
                var additionalHosts = resourceHosts(id, lookups, connectionTypes);
                if (additionalHosts.isEmpty()) {
                    // silently dropping a member would run the job on a subset of the cluster
                    throw new ExecutionTargetNotFoundException("No matching host for resource '" + id
                            + "' and the requested connection types");
                }
                hosts.addAll(additionalHosts);
            }
            return new ExecutionTargetsDTO(request.resourceId(), null, Map.of(), null, hosts);
        }

        var instances = lookups.serviceInstances(request.serviceName());
        if (instances == null || instances.isEmpty() || instances.get(0).serviceId() == null) {
            throw new ExecutionTargetNotFoundException("Service '" + request.serviceName() + "' not found");
        }
        var first = instances.get(0);
        hosts.addAll(ExecutionTargetsSelector.forServiceInstances(instances, connectionTypes, lookups::remoteAccesses));
        for (var id : additional) {
            var additionalHosts = resourceHosts(id, lookups, connectionTypes);
            if (additionalHosts.isEmpty()) {
                throw new ExecutionTargetNotFoundException("No matching host for resource '" + id
                        + "' and the requested connection types");
            }
            hosts.addAll(additionalHosts);
        }
        // Capability secrets are stored per single-host service; they are not resolved for multi-host services
        // (several hosts requested, several service instances or a cluster service).
        var multiHost = multiTarget || instances.size() > 1 || instances.stream().anyMatch(ServiceInstance::cluster);
        var secrets = multiHost ? null : new VaultSecretRefDTO(CAPABILITY_SECRETS_ENGINE, first.serviceId().toString());
        return new ExecutionTargetsDTO(request.resourceId(), first.serviceId(), first.meta(), secrets, hosts);
    }

    private static List<ExecutionTargetHostDTO> resourceHosts(UUID resourceId, Lookups lookups, Set<String> connectionTypes) {
        var address = lookups.resourceAddress(resourceId)
                .orElseThrow(() -> new ExecutionTargetNotFoundException("Resource '" + resourceId + "' not found"))
                .preferred()
                .orElseThrow(() -> new ResourceWithoutAddressException(resourceId));
        return ExecutionTargetsSelector.forResource(resourceId, address, lookups.remoteAccesses(resourceId), connectionTypes);
    }

    /** Additional resource ids without null, duplicates and the primary resource, in request order. */
    private static List<UUID> additionalIds(ExecutionTargetsRequestDTO request) {
        if (request.additionalResourceIds() == null) {
            return List.of();
        }
        var ids = new LinkedHashSet<UUID>();
        for (var id : request.additionalResourceIds()) {
            if (id == null) {
                throw new InvalidExecutionTargetsRequestException("additionalResourceIds must not contain null");
            }
            if (!id.equals(request.resourceId())) {
                ids.add(id);
            }
        }
        return List.copyOf(ids);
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
        if (request.additionalResourceIds() != null && request.additionalResourceIds().size() > MAX_ADDITIONAL_RESOURCES) {
            throw new InvalidExecutionTargetsRequestException(
                    "additionalResourceIds must not contain more than " + MAX_ADDITIONAL_RESOURCES + " entries");
        }
    }
}
