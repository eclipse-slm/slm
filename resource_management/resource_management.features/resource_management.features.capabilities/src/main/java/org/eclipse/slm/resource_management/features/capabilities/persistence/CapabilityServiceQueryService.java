package org.eclipse.slm.resource_management.features.capabilities.persistence;

import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class CapabilityServiceQueryService {

    private final CapabilityServiceJpaRepository repository;
    private final CapabilityServicePersistenceMapper mapper;

    public CapabilityServiceQueryService(
            CapabilityServiceJpaRepository repository,
            CapabilityServicePersistenceMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    public List<CapabilityService> getCapabilityServices() {
        return repository.findAll().stream().map(this::toDomain).toList();
    }

    public List<CapabilityService> getCapabilityServicesOfResource(UUID resourceId) {
        return repository.findByResourceId(resourceId).stream().map(this::toDomain).toList();
    }

    /** The ids of the capability services per resource; resources without any are missing in the result. */
    public Map<UUID, List<UUID>> getCapabilityServiceIdsOfResources(Collection<UUID> resourceIds) {
        return repository.findIdsByResourceIdIn(resourceIds).stream()
                .collect(Collectors.groupingBy(CapabilityServiceJpaRepository.ServiceOfResource::getResourceId,
                        Collectors.mapping(CapabilityServiceJpaRepository.ServiceOfResource::getId, Collectors.toList())));
    }

    public List<CapabilityService> getCapabilityServicesByCapabilityClass(Class capabilityClass) {
        return repository.findByCapabilityClass(capabilityClass.getSimpleName()).stream()
                .map(this::toDomain).toList();
    }

    private CapabilityService toDomain(CapabilityServiceEntity entity) {
        if (entity.getServiceClass() == CapabilityServiceClass.CLUSTER) {
            return mapper.toClusterDomain(entity);
        }
        return mapper.toDeviceDomain(entity);
    }
}
