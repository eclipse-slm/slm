package org.eclipse.slm.resource_management.features.capabilities.persistence;

import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.features.capabilities.CapabilityUtil;
import org.eclipse.slm.resource_management.features.capabilities.exceptions.CapabilityServiceNotFoundException;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeviceCapabilityService;
import org.eclipse.slm.resource_management.common.aas.submodels.aid.ProvidedServicesChangedEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class DeviceCapabilityServicePersistence {

    public static final String CAPABILITY_SERVICE_POLICY_PREFIX = "capability-service_";

    private final CapabilityServiceJpaRepository repository;
    private final CapabilityJpaRepository capabilityJpaRepository;
    private final CapabilityServicePersistenceMapper mapper;
    private final AccessControlService accessControlService;
    private final ApplicationEventPublisher events;

    public DeviceCapabilityServicePersistence(
            CapabilityServiceJpaRepository repository,
            CapabilityJpaRepository capabilityJpaRepository,
            CapabilityServicePersistenceMapper mapper,
            AccessControlService accessControlService,
            ApplicationEventPublisher events) {
        this.repository = repository;
        this.capabilityJpaRepository = capabilityJpaRepository;
        this.mapper = mapper;
        this.accessControlService = accessControlService;
        this.events = events;
    }

    /** The AID of the resource follows the services it reports ({@code slm_services}). */
    private void providedServicesChanged(UUID resourceId) {
        events.publishEvent(new ProvidedServicesChangedEvent(resourceId));
    }

    /** @param vaultGroupId id of the Vault group of the owner group, see {@link OwnerGroupVault#groupId} */
    public DeviceCapabilityService addDeviceCapability(
            Capability capability, UUID resourceId, CapabilityServiceStatus status,
            Boolean isManaged, Map<String, String> configParameter, String fullPathOwnerGroupId, String vaultGroupId) {
        UUID serviceId = UUID.randomUUID();
        DeviceCapabilityService service = new DeviceCapabilityService(
                resourceId, serviceId, capability, status, isManaged,
                CapabilityUtil.withoutSecretConfigParameter(capability, configParameter));
        service.setVaultPath(OwnerGroupVault.capabilityPath(vaultGroupId, serviceId));
        CapabilityServiceEntity entity = mapper.toEntity(service);
        repository.save(entity);
        accessControlService.createSingleObjectPolicy(
                CAPABILITY_SERVICE_POLICY_PREFIX + serviceId, fullPathOwnerGroupId,
                AccessControlObjectType.CAPABILITY_SERVICE, serviceId);
        return mapper.toDeviceDomain(entity);
    }

    public void updateCapabilityService(DeviceCapabilityService service) {
        var before = repository.findById(service.getServiceId()).map(CapabilityServiceEntity::getProvidedServices).orElse(null);
        repository.save(mapper.toEntity(service));
        if (!java.util.Objects.equals(before, service.getProvidedServices())) {
            providedServicesChanged(service.getResourceId());
        }
    }

    public void removeDeviceCapability(Capability capability, UUID resourceId) {
        repository.findByResourceIdAndCapabilityId(resourceId, capability.getId())
                .ifPresent(entity -> {
                    repository.deleteById(entity.getId());
                    accessControlService.removeObjectFromAllPolicies(
                            AccessControlObjectType.CAPABILITY_SERVICE, entity.getId());
                    if (entity.getProvidedServices() != null) {
                        providedServicesChanged(resourceId);
                    }
                });
    }

    public void removeCapabilityServiceFromAllResources(Capability capability) {
        repository.findAll().stream()
                .filter(e -> capability.getId().equals(e.getCapabilityId()))
                .forEach(e -> {
                    repository.deleteById(e.getId());
                    accessControlService.removeObjectFromAllPolicies(
                            AccessControlObjectType.CAPABILITY_SERVICE, e.getId());
                    if (e.getProvidedServices() != null && e.getResourceId() != null) {
                        providedServicesChanged(e.getResourceId());
                    }
                });
    }

    public List<DeviceCapabilityService> getDeviceCapabilityServicesOfResource(UUID resourceId) {
        return repository.findByResourceId(resourceId).stream()
                .filter(e -> e.getServiceClass() == CapabilityServiceClass.DEVICE)
                .map(mapper::toDeviceDomain)
                .toList();
    }

    public DeviceCapabilityService getCapabilityServiceOfResourceByCapabilityId(UUID capabilityId, UUID resourceId) {
        var entity = repository.findByResourceIdAndCapabilityId(resourceId, capabilityId)
                .orElseThrow(() -> new CapabilityServiceNotFoundException(
                        "Resource[id='" + resourceId + "'] has no capability service for capability[id='" + capabilityId + "']"));
        return mapper.toDeviceDomain(entity);
    }
}
