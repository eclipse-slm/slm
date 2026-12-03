package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
 * Capability secrets are only returned if exactly one resource is requested and the service has exactly one
 * (non-cluster) instance; otherwise they are omitted ({@code null}), only host connection data is returned.
 * Cluster service instances themselves are never hosts (see {@link ExecutionTargetsSelector}). Hosts are returned in
 * request order; for several resources each must yield a host (a single resource without matching host yields no
 * hosts, the caller decides). With a {@code serviceName} the hosts of its instances come first, followed by the hosts of the
 * requested resources the service has no instance on. The extra groups of a requested resource are added to all
 * hosts of that resource. All lookups run with the caller's identity, so the caller must be allowed on every
 * resource.
 */
@Component
public class ExecutionTargetsResolver {

    /** Capability service secrets engine, see SingleHostCapabilitiesVaultClient.VAULT_SECRETS_ENGINE_NAME. */
    static final String CAPABILITY_SECRETS_ENGINE = "capabilities";

    /** Hard upper bound of {@code targets}; the ansible service enforces its own (lower) limit. */
    static final int MAX_TARGETS = 200;

    public interface Lookups {
        /** Address data of the resource, empty if the resource does not exist. */
        Optional<ResourceAddress> resourceAddress(UUID resourceId);

        List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId);

        List<ServiceInstance> serviceInstances(String serviceName);
    }

    public ExecutionTargetsDTO resolve(ExecutionTargetsRequestDTO request, Lookups lookups) {
        validate(request);
        var connectionTypes = request.connectionTypes() == null ? Set.<String>of() : request.connectionTypes();
        var targets = request.targets();

        List<ExecutionTargetHostDTO> hosts = new ArrayList<>();
        if (request.serviceName() == null) {
            for (var target : targets) {
                hosts.addAll(resourceHosts(target.resourceId(), lookups, connectionTypes, targets.size() > 1));
            }
            return new ExecutionTargetsDTO(null, Map.of(), null, withExtraGroups(hosts, targets));
        }

        var instances = lookups.serviceInstances(request.serviceName());
        if (instances == null || instances.isEmpty() || instances.get(0).serviceId() == null) {
            throw new ExecutionTargetNotFoundException("Service '" + request.serviceName() + "' not found");
        }
        var first = instances.get(0);
        var serviceHosts = ExecutionTargetsSelector.forServiceInstances(instances, connectionTypes, lookups::remoteAccesses);
        hosts.addAll(serviceHosts);
        var covered = new HashSet<UUID>();
        serviceHosts.forEach(h -> covered.add(h.resourceId()));
        for (var target : targets) {
            if (covered.contains(target.resourceId())) {
                continue;
            }
            hosts.addAll(resourceHosts(target.resourceId(), lookups, connectionTypes, true));
        }
        // Capability secrets are stored per single-host service; they are not resolved for several resources,
        // several service instances or a cluster service.
        var multiHost = targets.size() > 1 || instances.size() > 1 || instances.stream().anyMatch(ServiceInstance::cluster);
        var secrets = multiHost ? null : new VaultSecretRefDTO(CAPABILITY_SECRETS_ENGINE, first.serviceId().toString());
        return new ExecutionTargetsDTO(first.serviceId(), first.meta(), secrets, withExtraGroups(hosts, targets));
    }

    /** Adds the extra groups of the requested resources to their hosts. */
    private static List<ExecutionTargetHostDTO> withExtraGroups(List<ExecutionTargetHostDTO> hosts,
                                                                List<ExecutionTargetResourceDTO> targets) {
        var extra = new HashMap<UUID, List<String>>();
        for (var target : targets) {
            if (target.groups() != null && !target.groups().isEmpty()) {
                extra.put(target.resourceId(), target.groups());
            }
        }
        if (extra.isEmpty()) {
            return hosts;
        }
        var result = new ArrayList<ExecutionTargetHostDTO>(hosts.size());
        for (var host : hosts) {
            var add = extra.get(host.resourceId());
            if (add == null) {
                result.add(host);
                continue;
            }
            var groups = new LinkedHashSet<String>();
            if (host.groups() != null) {
                groups.addAll(host.groups());
            }
            add.stream().filter(g -> g != null && !g.isBlank()).forEach(groups::add);
            result.add(new ExecutionTargetHostDTO(host.name(), host.resourceId(), List.copyOf(groups),
                    host.connectionType(), host.port(), host.username(), host.credentialId(), host.local()));
        }
        return result;
    }

    private static List<ExecutionTargetHostDTO> resourceHosts(UUID resourceId, Lookups lookups, Set<String> connectionTypes,
                                                              boolean failIfNoHost) {
        var address = lookups.resourceAddress(resourceId)
                .orElseThrow(() -> new ExecutionTargetNotFoundException("Resource '" + resourceId + "' not found"))
                .preferred()
                .orElseThrow(() -> new ResourceWithoutAddressException(resourceId));
        var hosts = ExecutionTargetsSelector.forResource(resourceId, address, lookups.remoteAccesses(resourceId), connectionTypes);
        if (failIfNoHost && hosts.isEmpty()) {
            // silently dropping a resource would run the job on a subset of the requested resources
            throw new ExecutionTargetNotFoundException("No matching host for resource '" + resourceId
                    + "' and the requested connection types");
        }
        return hosts;
    }

    private static void validate(ExecutionTargetsRequestDTO request) {
        if (request == null) {
            throw new InvalidExecutionTargetsRequestException("Request body is required");
        }
        if (request.targets() == null || request.targets().isEmpty()) {
            throw new InvalidExecutionTargetsRequestException("targets must not be empty");
        }
        if (request.targets().size() > MAX_TARGETS) {
            throw new InvalidExecutionTargetsRequestException(
                    "targets must not contain more than " + MAX_TARGETS + " entries");
        }
        var seen = new HashSet<UUID>();
        for (var target : request.targets()) {
            if (target == null || target.resourceId() == null) {
                throw new InvalidExecutionTargetsRequestException("targets must not contain null or entries without resourceId");
            }
            if (!seen.add(target.resourceId())) {
                throw new InvalidExecutionTargetsRequestException("targets must not contain duplicate resources");
            }
        }
        if (request.serviceName() != null && request.serviceName().isBlank()) {
            throw new InvalidExecutionTargetsRequestException("serviceName must not be blank (omit it to target the resources)");
        }
    }
}
