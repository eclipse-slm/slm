package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/**
 * The member resources of a cluster as hosts of an ansible job: {@code primary} becomes the job's resource
 * ({@code slm_primary}), {@code additional} the {@code additionalResourceIds} ({@code slm_additional}).
 *
 * <p>The primary is the first member of the first cluster member type (in the order of the capability's member types)
 * that has members, e.g. the master; members are ordered by id within a type, so the choice is deterministic. Members
 * of types unknown to the capability follow last. A cluster without members has no primary (the job then runs on
 * localhost only).
 */
record ClusterTargets(UUID primary, List<UUID> additional) {

    static ClusterTargets ofMembers(MultiHostCapabilityService cluster) {
        var memberMapping = cluster.getMemberMapping();
        if (memberMapping == null || memberMapping.isEmpty()) {
            return new ClusterTargets(null, List.of());
        }
        var typeOrder = new ArrayList<String>();
        cluster.getCapability().getClusterMemberTypes().forEach(t -> typeOrder.add(t.getName()));
        var byType = new LinkedHashMap<String, List<UUID>>();
        typeOrder.forEach(t -> byType.put(t, new ArrayList<>()));
        memberMapping.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
                .forEach(e -> byType.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey()));
        var ordered = byType.values().stream().flatMap(List::stream).toList();
        return new ClusterTargets(ordered.get(0), ordered.subList(1, ordered.size()));
    }

    /**
     * Scale: the resource to add / remove is the primary (target host of the job), the current members are the
     * additional hosts.
     */
    static ClusterTargets ofScale(MultiHostCapabilityService cluster, UUID resourceId) {
        var members = ofMembers(cluster);
        var additional = new ArrayList<UUID>();
        if (members.primary() != null) {
            additional.add(members.primary());
        }
        additional.addAll(members.additional());
        additional.remove(resourceId);
        return new ClusterTargets(resourceId, List.copyOf(additional));
    }
}
