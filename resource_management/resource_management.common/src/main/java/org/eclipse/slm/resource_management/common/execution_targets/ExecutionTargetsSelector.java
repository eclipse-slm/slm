package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Selection rules for Ansible target hosts. Port of the former inventory helper role
 * (fabos-slm-inventory-helper) as a pure function.
 */
public final class ExecutionTargetsSelector {

    private static final Logger LOG = LoggerFactory.getLogger(ExecutionTargetsSelector.class);

    /** Legacy dummy address of Kubernetes cluster nodes/services registered by ClusterCreateFunctions. */
    static final String LEGACY_KUBERNETES_CLUSTER_ADDRESS = "kubernetes-cluster";
    static final String META_CONNECTION_TYPE = "connectionType";

    /** Deterministic choice among several matching remote accesses: ConnectionType enum order, then remote access id. */
    private static final Comparator<RemoteAccessDTOReadMinimal> REMOTE_ACCESS_ORDER =
            Comparator.<RemoteAccessDTOReadMinimal>comparingInt(ra -> ra.getConnectionType().ordinal())
                    .thenComparing(ra -> ra.getId().toString());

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
            if (isCluster(instance)) {
                continue;
            }
            if (instance.address() == null || instance.address().isBlank()) {
                LOG.warn("Skipping service instance '{}' on node '{}': no address", instance.serviceId(), instance.nodeId());
                continue;
            }
            var metaConnectionType = normalize(instance.meta().get(META_CONNECTION_TYPE));

            if (metaConnectionType != null && requestedNonRemote.contains(metaConnectionType)) {
                hosts.add(new ExecutionTargetHostDTO(instance.address(), instance.nodeId(),
                        groups(instance.tags(), metaConnectionType), metaConnectionType, instance.port(), null, null, null, true));
                continue;
            }

            if (!requestedRemote.isEmpty()) {
                if (instance.nodeId() == null) {
                    LOG.warn("Skipping service instance '{}': no node id to delegate to", instance.serviceId());
                    continue;
                }
                firstMatchingRemoteAccess(remoteAccessesOfNode.apply(instance.nodeId()), requestedRemote)
                        .ifPresent(ra -> hosts.add(remoteHost(instance.address(), instance.nodeId(), instance.tags(), ra)));
            }
        }
        return hosts;
    }

    /**
     * Cluster capabilities are registered by ClusterCreateFunctions as a dummy Consul node/service with
     * node meta {@code resource_type=cluster} and the address {@code <capability>-cluster} (e.g.
     * "kubernetes-cluster"). Such instances are no real hosts and are skipped. The explicit marker is
     * authoritative; the only address-based fallback is an exact (case-insensitive) match on the legacy
     * address "kubernetes-cluster". Real hosts whose name merely ends in "-cluster" are not skipped.
     */
    private static boolean isCluster(ServiceInstance instance) {
        return instance.cluster() || LEGACY_KUBERNETES_CLUSTER_ADDRESS.equalsIgnoreCase(instance.address());
    }

    private static ExecutionTargetHostDTO remoteHost(String address, UUID resourceId, List<String> tags,
                                                     RemoteAccessDTOReadMinimal ra) {
        var type = normalize(ra.getConnectionType().name());
        return new ExecutionTargetHostDTO(address, resourceId, groups(tags, type), type, ra.getConnectionPort(),
                ra.getUsername(), ra.getCredentialId(), ra.getCredentialPath(), false);
    }

    private static List<String> groups(List<String> tags, String connectionType) {
        var groups = new LinkedHashSet<>(tags);
        groups.add(connectionType);
        return List.copyOf(groups);
    }

    private static Optional<RemoteAccessDTOReadMinimal> firstMatchingRemoteAccess(
            List<RemoteAccessDTOReadMinimal> remoteAccesses, Set<String> requestedRemote) {
        if (remoteAccesses == null) {
            return Optional.empty();
        }
        return remoteAccesses.stream()
                .filter(Objects::nonNull)
                .filter(ra -> ra.getConnectionType() != null)
                .filter(ra -> requestedRemote.contains(normalize(ra.getConnectionType().name())))
                .min(REMOTE_ACCESS_ORDER);
    }

    private static Set<String> remoteTypes(Collection<String> requested) {
        return typesOf(requested, true);
    }

    private static Set<String> nonRemoteTypes(Collection<String> requested) {
        return typesOf(requested, false);
    }

    private static Set<String> typesOf(Collection<String> requested, boolean remote) {
        var result = new HashSet<String>();
        for (var type : ConnectionType.values()) {
            if (type.getRemoteAccess() == remote && containsIgnoreCase(requested, type.name())) {
                result.add(normalize(type.name()));
            }
        }
        return result;
    }

    private static boolean containsIgnoreCase(Collection<String> values, String value) {
        return values.stream().filter(Objects::nonNull).anyMatch(v -> !v.isBlank() && v.strip().equalsIgnoreCase(value));
    }

    private static String normalize(String connectionType) {
        if (connectionType == null || connectionType.isBlank() || "null".equals(connectionType)) {
            return null;
        }
        return connectionType.toLowerCase(Locale.ROOT);
    }
}
