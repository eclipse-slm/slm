package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
public class ServiceInstancePersistence {

    public static final String SERVICE_INSTANCE_POLICY_PREFIX = "service-instance_";

    private final ServiceInstanceJpaRepository repository;
    private final ServiceInstancePersistenceMapper mapper;
    private final AccessControlService accessControlService;

    public ServiceInstancePersistence(ServiceInstanceJpaRepository repository,
                                      ServiceInstancePersistenceMapper mapper,
                                      AccessControlService accessControlService) {
        this.repository = repository;
        this.mapper = mapper;
        this.accessControlService = accessControlService;
    }

    // Row and owner policy must land together: an instance without a policy is invisible to its
    // owner forever, a policy without an instance grants access to nothing.
    @Transactional
    public ServiceInstance create(ServiceInstance serviceInstance, String fullPathOwnerGroupId) {
        return this.create(serviceInstance, java.util.List.of(fullPathOwnerGroupId));
    }

    /** As above with several owners (e.g. all owner groups of the target resource): one policy per owner. */
    @Transactional
    public ServiceInstance create(ServiceInstance serviceInstance, java.util.Collection<String> owners) {
        var entity = mapper.toEntity(serviceInstance);
        repository.save(entity);
        var index = 0;
        for (var owner : owners) {
            accessControlService.createSingleObjectPolicy(
                    SERVICE_INSTANCE_POLICY_PREFIX + serviceInstance.getId() + (index++ == 0 ? "" : "-" + index),
                    owner,
                    ServiceInstanceObjectTypes.SERVICE_INSTANCE,
                    serviceInstance.getId());
        }
        return mapper.toDomain(entity);
    }

    public void update(ServiceInstance serviceInstance) {
        repository.save(mapper.toEntity(serviceInstance));
    }

    @Transactional
    public void delete(UUID serviceInstanceId) {
        repository.deleteById(serviceInstanceId);
        accessControlService.removeObjectFromAllPolicies(
                ServiceInstanceObjectTypes.SERVICE_INSTANCE, serviceInstanceId);
    }

    public List<ServiceInstance> getAccessible(UserContext userContext) {
        Optional<Set<UUID>> accessibleIds = accessControlService.getAccessibleObjectIds(
                userContext, ServiceInstanceObjectTypes.SERVICE_INSTANCE);

        List<ServiceInstanceEntity> entities;
        if (accessibleIds.isPresent()) {
            Set<UUID> ids = accessibleIds.get();
            entities = ids.isEmpty() ? List.of() : repository.findByIdIn(ids);
        } else {
            entities = repository.findAll();
        }

        return entities.stream().map(mapper::toDomain).toList();
    }

    public Optional<ServiceInstance> getById(UUID serviceInstanceId, UserContext userContext) {
        return this.getById(serviceInstanceId, userContext, AccessMode.WRITE);
    }

    /**
     * The instance if the user may access it in the given mode. The policies grant the same for every mode; the mode
     * only decides whether the system role bypasses them (READ and EXECUTE: yes, e.g. an approved change request that
     * runs as system; WRITE: no).
     */
    public Optional<ServiceInstance> getById(UUID serviceInstanceId, UserContext userContext, AccessMode mode) {
        if (!accessControlService.hasAccess(
                ServiceInstanceObjectTypes.SERVICE_INSTANCE, serviceInstanceId, userContext, mode)) {
            return Optional.empty();
        }
        return repository.findById(serviceInstanceId).map(mapper::toDomain);
    }

    public Optional<ServiceInstance> getByIdUnfiltered(UUID serviceInstanceId) {
        return repository.findById(serviceInstanceId).map(mapper::toDomain);
    }

    /** All service instances on a resource (or cluster), without access check */
    public List<ServiceInstance> getByResourceIdUnfiltered(UUID resourceId) {
        return repository.findByResourceId(resourceId).stream().map(mapper::toDomain).toList();
    }

    /** All service instances, without access check */
    public List<ServiceInstance> getAllUnfiltered() {
        return repository.findAll().stream().map(mapper::toDomain).toList();
    }

    public Set<String> getOwnerGroups(UUID serviceInstanceId) {
        return accessControlService.getSubjectsForObject(
                ServiceInstanceObjectTypes.SERVICE_INSTANCE, serviceInstanceId);
    }
}
