package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The member resources of a cluster as targets of an ansible job. Every member gets the name of its cluster member
 * type (e.g. {@code k3s_server}, {@code k3s_agent}) as inventory group. For scale jobs the resource to add / remove
 * additionally is in the group {@value #GROUP_SCALE_TARGET}; the existing members only get their member type groups.
 *
 * <p>The targets are ordered by the order of the capability's member types, then by resource id within a type, so the
 * order is deterministic. Members of types unknown to the capability follow last. A cluster without members has no
 * targets (the job then runs on localhost only).
 */
final class ClusterTargets {

    /** Inventory group of the resource a scale job adds or removes. */
    static final String GROUP_SCALE_TARGET = "scale_target";

    private ClusterTargets() {
    }

    /** All members of the cluster (create, delete). */
    static List<AnsibleJobTargetDTO> ofMembers(MultiHostCapabilityService cluster) {
        return ofMemberMapping(cluster).entrySet().stream()
                .map(e -> AnsibleJobTargetDTO.of(e.getKey(), e.getValue()))
                .toList();
    }

    /**
     * The members of the cluster plus the scaled resource in the group {@value #GROUP_SCALE_TARGET}.
     *
     * @param resourceId the resource that is added / removed
     * @param memberType the member type of {@code resourceId} when it is added; ignored if the resource is a member
     *                   already (scale down), then its current member type is used. May be {@code null}.
     */
    static List<AnsibleJobTargetDTO> ofScale(MultiHostCapabilityService cluster, UUID resourceId, String memberType) {
        var mapping = new LinkedHashMap<>(ofMemberMapping(cluster));
        var targets = new ArrayList<AnsibleJobTargetDTO>();
        mapping.forEach((id, type) -> {
            if (!id.equals(resourceId)) {
                targets.add(AnsibleJobTargetDTO.of(id, type));
            }
        });
        var type = mapping.getOrDefault(resourceId, memberType);
        targets.add(type == null ? AnsibleJobTargetDTO.of(resourceId, GROUP_SCALE_TARGET)
                : AnsibleJobTargetDTO.of(resourceId, type, GROUP_SCALE_TARGET));
        return List.copyOf(targets);
    }

    /** Member resource id to member type name, ordered as described in the class comment. */
    private static Map<UUID, String> ofMemberMapping(MultiHostCapabilityService cluster) {
        var memberMapping = cluster.getMemberMapping();
        var result = new LinkedHashMap<UUID, String>();
        if (memberMapping == null || memberMapping.isEmpty()) {
            return result;
        }
        var byType = new LinkedHashMap<String, List<UUID>>();
        cluster.getCapability().getClusterMemberTypes().forEach(t -> byType.put(t.getName(), new ArrayList<>()));
        memberMapping.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(e -> byType.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey()));
        byType.forEach((type, ids) -> ids.forEach(id -> result.put(id, type)));
        return result;
    }
}
