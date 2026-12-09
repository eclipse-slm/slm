package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;

import java.util.LinkedHashMap;
import java.util.Map;

/** Payload of the cluster notifications, so the UI can tell which cluster a notification is about. */
final class ClusterNotifications {

    private ClusterNotifications() {
    }

    /**
     * {@code clusterId}, {@code clusterName} (the cluster name read from the kubeconfig if there is one, as shown in
     * the UI, else the service name) and {@code clusterType} (name of the cluster capability).
     */
    static Map<String, Object> payload(ClusterCapabilityService cluster) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("clusterId", cluster.getServiceId().toString());
        var customMeta = cluster.getCustomMeta();
        var name = customMeta == null ? null : customMeta.get("cluster_name");
        payload.put("clusterName", name != null && !name.isBlank() ? name : cluster.getServiceName());
        payload.put("clusterType", cluster.getCapability().getName());
        return payload;
    }
}
