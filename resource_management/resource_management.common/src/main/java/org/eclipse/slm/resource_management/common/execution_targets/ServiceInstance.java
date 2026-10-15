package org.eclipse.slm.resource_management.common.execution_targets;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One instance of a capability service, independent of the backing registry (Consul today, RM database later). */
public record ServiceInstance(UUID serviceId, UUID nodeId, String address, Integer port,
                              List<String> tags, Map<String, String> meta) {
}
