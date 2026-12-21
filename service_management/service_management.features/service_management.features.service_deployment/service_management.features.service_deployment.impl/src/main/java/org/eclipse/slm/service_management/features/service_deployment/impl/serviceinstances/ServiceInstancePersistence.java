package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessGrant;
import org.eclipse.slm.common.access.AccessLevel;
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
        return this.create(serviceInstance, owners, List.of());
    }

    /**
     * As above, plus subjects that may operate the instance without owning it ({@link AccessLevel#OPERATE}, e.g. the
     * agent that asked for it). A subject that is also an owner stays owner.
     */
    @Transactional
    public ServiceInstance create(ServiceInstance serviceInstance, java.util.Collection<String> owners,
                                  java.util.Collection<String> operators) {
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
        for (var operator : operators) {
            if (!owners.contains(operator)) {
                this.grant(serviceInstance.getId(), operator, AccessLevel.OPERATE);
            }
        }
        return mapper.toDomain(entity);
    }

    /** Who may access the instance and how (highest level per subject). */
    public List<AccessGrant> getGrants(UUID serviceInstanceId) {
        return accessControlService.getGrants(ServiceInstanceObjectTypes.SERVICE_INSTANCE, serviceInstanceId);
    }

    /** Gives the subject exactly this level on the instance (replaces its own policy for the instance). */
    @Transactional
    public void grant(UUID serviceInstanceId, String subject, AccessLevel accessLevel) {
        accessControlService.grant(SERVICE_INSTANCE_POLICY_PREFIX + serviceInstanceId + "_" + subject,
                subject, ServiceInstanceObjectTypes.SERVICE_INSTANCE, serviceInstanceId, accessLevel);
    }

    /** Removes the subject's own policy for the instance; whether there was one. */
    @Transactional
    public boolean revoke(UUID serviceInstanceId, String subject) {
        return accessControlService.revoke(subject, ServiceInstanceObjectTypes.SERVICE_INSTANCE, serviceInstanceId);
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

    /** The instances the user may read (see {@link #getAccessible(UserContext, AccessMode)}). */
    public List<ServiceInstance> getAccessible(UserContext userContext) {
        return this.getAccessible(userContext, AccessMode.READ);
    }

    /** The instances the user may access in the given mode (system role: all for READ and EXECUTE). */
    public List<ServiceInstance> getAccessible(UserContext userContext, AccessMode mode) {
        Optional<Set<UUID>> accessibleIds = accessControlService.getAccessibleObjectIds(
                userContext, ServiceInstanceObjectTypes.SERVICE_INSTANCE, mode);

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
     * The instance if the user may access it in the given mode: READ needs at least {@link AccessLevel#READ}, EXECUTE
     * (jobs) {@link AccessLevel#OPERATE}, WRITE (change, delete, access) {@link AccessLevel#OWNER}. The system role
     * bypasses the policies for READ and EXECUTE (e.g. an approved change request that runs as system), not for WRITE.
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

    /** The owners of the instance (groups or personal subjects with {@link AccessLevel#OWNER}). */
    public Set<String> getOwnerGroups(UUID serviceInstanceId) {
        return accessControlService.getSubjectsForObject(
                ServiceInstanceObjectTypes.SERVICE_INSTANCE, serviceInstanceId, AccessLevel.OWNER);
    }
}
