package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;

import java.util.*;
import java.util.function.Function;

/**
 * Selection rules for Ansible target hosts. Port of the former inventory helper role
 * (fabos-slm-inventory-helper) as a pure function.
 */
public final class ExecutionTargetsSelector {

    static final String KUBERNETES_CLUSTER_ADDRESS = "kubernetes-cluster";
    static final String META_CONNECTION_TYPE = "connectionType";

    private ExecutionTargetsSelector() {
    }

    public static List<ExecutionTargetHostDTO> forResource(UUID resourceId, String address,
                                                           List<RemoteAccessDTOReadMinimal> remoteAccesses,
                                                           Set<String> requestedConnectionTypes) {
        var requestedRemote = remoteTypes(requestedConnectionTypes);
        return firstMatchingRemoteAccess(remoteAccesses, requestedRemote)
                .map(ra -> remoteHost(address, resourceId, List.of(), ra))
                .map(List::of)
                .orElse(List.of());
    }

    public static List<ExecutionTargetHostDTO> forServiceInstances(
            List<ServiceInstance> instances,
            Set<String> requestedConnectionTypes,
            Function<UUID, List<RemoteAccessDTOReadMinimal>> remoteAccessesOfNode) {

        var requestedRemote = remoteTypes(requestedConnectionTypes);
        var requestedNonRemote = nonRemoteTypes(requestedConnectionTypes);
        var hosts = new ArrayList<ExecutionTargetHostDTO>();

        for (var instance : instances) {
            if (KUBERNETES_CLUSTER_ADDRESS.equals(instance.address())) {
                continue;
            }
            var metaConnectionType = normalize(instance.meta().get(META_CONNECTION_TYPE));

            if (metaConnectionType != null && requestedNonRemote.contains(metaConnectionType)) {
                var groups = new ArrayList<>(instance.tags());
                groups.add(metaConnectionType);
                hosts.add(new ExecutionTargetHostDTO(instance.address(), instance.nodeId(), groups,
                        metaConnectionType, instance.port(), null, null, true));
                continue;
            }

            if (!requestedRemote.isEmpty()) {
                firstMatchingRemoteAccess(remoteAccessesOfNode.apply(instance.nodeId()), requestedRemote)
                        .ifPresent(ra -> hosts.add(remoteHost(instance.address(), instance.nodeId(), instance.tags(), ra)));
            }
        }
        return hosts;
    }

    private static ExecutionTargetHostDTO remoteHost(String address, UUID resourceId, List<String> tags,
                                                     RemoteAccessDTOReadMinimal ra) {
        var type = normalize(ra.getConnectionType().name());
        var groups = new ArrayList<>(tags);
        groups.add(type);
        return new ExecutionTargetHostDTO(address, resourceId, groups, type, ra.getConnectionPort(),
                ra.getUsername(), ra.getCredentialId(), false);
    }

    private static Optional<RemoteAccessDTOReadMinimal> firstMatchingRemoteAccess(
            List<RemoteAccessDTOReadMinimal> remoteAccesses, Set<String> requestedRemote) {
        return remoteAccesses.stream()
                .filter(ra -> requestedRemote.contains(normalize(ra.getConnectionType().name())))
                .findFirst();
    }

    private static Set<String> remoteTypes(Set<String> requested) {
        var result = new HashSet<String>();
        for (var type : ConnectionType.values()) {
            if (type.getRemoteAccess() && containsIgnoreCase(requested, type.name())) {
                result.add(normalize(type.name()));
            }
        }
        return result;
    }

    private static Set<String> nonRemoteTypes(Set<String> requested) {
        var result = new HashSet<String>();
        for (var type : ConnectionType.values()) {
            if (!type.getRemoteAccess() && containsIgnoreCase(requested, type.name())) {
                result.add(normalize(type.name()));
            }
        }
        return result;
    }

    private static boolean containsIgnoreCase(Set<String> values, String value) {
        return values.stream().anyMatch(v -> v.equalsIgnoreCase(value));
    }

    private static String normalize(String connectionType) {
        if (connectionType == null || connectionType.isBlank() || "null".equals(connectionType)) {
            return null;
        }
        return connectionType.toLowerCase(Locale.ROOT);
    }
}
