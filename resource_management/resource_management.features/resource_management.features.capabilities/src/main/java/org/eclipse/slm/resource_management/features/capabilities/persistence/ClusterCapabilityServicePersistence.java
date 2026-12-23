package org.eclipse.slm.resource_management.features.capabilities.persistence;

import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Component
public class ClusterCapabilityServicePersistence {

    public static final String CAPABILITY_SERVICE_POLICY_PREFIX = "capability-service_";
    static final String MEMBER_POLICY_INFIX = "_member-group_";

    private final CapabilityServiceJpaRepository repository;
    private final CapabilityServicePersistenceMapper mapper;
    private final AccessControlService accessControlService;

    public ClusterCapabilityServicePersistence(
            CapabilityServiceJpaRepository repository,
            CapabilityServicePersistenceMapper mapper,
            AccessControlService accessControlService) {
        this.repository = repository;
        this.mapper = mapper;
        this.accessControlService = accessControlService;
    }

    public ClusterCapabilityService save(ClusterCapabilityService service, String fullPathOwnerGroupId) {
        boolean isNew = repository.findById(service.getServiceId()).isEmpty();
        repository.save(mapper.toEntity(service));
        if (isNew) {
            if (fullPathOwnerGroupId != null) {
                accessControlService.createSingleObjectPolicy(
                        CAPABILITY_SERVICE_POLICY_PREFIX + service.getServiceId(),
                        fullPathOwnerGroupId,
                        AccessControlObjectType.CAPABILITY_SERVICE,
                        service.getServiceId());
            }
            grantAccessToGroupsOfMembers(service, fullPathOwnerGroupId);
        }
        return service;
    }

    /**
     * Groups with access to a member resource also get access to the cluster, as the read rules on the member
     * resources did before the access control moved to the database. Without this, a cluster built from the resources
     * of another group is only visible to the creating group.
     */
    private void grantAccessToGroupsOfMembers(ClusterCapabilityService service, String fullPathOwnerGroupId) {
        if (service.getMemberMapping() == null) {
            return;
        }
        var memberGroups = new TreeSet<String>();
        for (var memberResourceId : service.getMemberMapping().keySet()) {
            memberGroups.addAll(accessControlService.getSubjectsForObject(
                    AccessControlObjectType.RESOURCE, memberResourceId));
        }
        if (fullPathOwnerGroupId != null) {
            memberGroups.remove(fullPathOwnerGroupId);
        }
        for (var group : memberGroups) {
            accessControlService.createSingleObjectPolicy(
                    CAPABILITY_SERVICE_POLICY_PREFIX + service.getServiceId() + MEMBER_POLICY_INFIX + group,
                    group,
                    AccessControlObjectType.CAPABILITY_SERVICE,
                    service.getServiceId());
        }
    }

    public void update(ClusterCapabilityService service) {
        repository.save(mapper.toEntity(service));
    }

    public Optional<ClusterCapabilityService> getById(UUID serviceId) {
        return repository.findById(serviceId)
                .filter(e -> e.getServiceClass() == CapabilityServiceClass.CLUSTER)
                .map(mapper::toClusterDomain);
    }

    public List<ClusterCapabilityService> getAll() {
        return repository.findByServiceClass(CapabilityServiceClass.CLUSTER).stream()
                .map(mapper::toClusterDomain)
                .toList();
    }

    public List<ClusterCapabilityService> getServicesOfResource(UUID resourceId) {
        return repository.findByServiceClass(CapabilityServiceClass.CLUSTER).stream()
                .filter(e -> resourceId.equals(e.getResourceId())
                        || (e.getMemberMapping() != null && e.getMemberMapping().containsKey(resourceId)))
                .map(mapper::toClusterDomain)
                .toList();
    }

    /** The resources among the given ones for which {@link #getServicesOfResource} returns a cluster. */
    public Set<UUID> getMembersAmong(Collection<UUID> resourceIds) {
        var members = new HashSet<UUID>();
        for (var cluster : repository.findByServiceClass(CapabilityServiceClass.CLUSTER)) {
            members.add(cluster.getResourceId());
            if (cluster.getMemberMapping() != null) {
                members.addAll(cluster.getMemberMapping().keySet());
            }
        }
        members.retainAll(new HashSet<>(resourceIds));
        return members;
    }

    public void delete(UUID serviceId) {
        repository.deleteById(serviceId);
        accessControlService.removeObjectFromAllPolicies(AccessControlObjectType.CAPABILITY_SERVICE, serviceId);
    }
}
