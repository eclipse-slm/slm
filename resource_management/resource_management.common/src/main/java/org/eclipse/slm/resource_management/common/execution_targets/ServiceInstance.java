package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * One instance of a capability service, independent of the backing registry (Consul today, RM database later).
 *
 * @param vaultPath path of the secrets of the service in the Vault engine {@code capabilities}, null if it has none
 * @param cluster true if the instance represents a cluster (dummy node) rather than a real host
 */
public record ServiceInstance(UUID serviceId, UUID nodeId, String address, Integer port,
                              List<String> tags, Map<String, String> meta, boolean cluster, String vaultPath) {

    public ServiceInstance {
        tags = tags == null ? List.of() : tags.stream().filter(Objects::nonNull).toList();
        meta = meta == null ? Map.of() : meta.entrySet().stream()
                .filter(e -> e.getKey() != null && e.getValue() != null)
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public ServiceInstance(UUID serviceId, UUID nodeId, String address, Integer port,
                           List<String> tags, Map<String, String> meta) {
        this(serviceId, nodeId, address, port, tags, meta, false, null);
    }
}
