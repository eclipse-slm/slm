package org.eclipse.slm.resource_management.features.capabilities;

import tools.jackson.core.JacksonException;
import org.eclipse.slm.resource_management.common.actions.AnsibleActionValidator;
import org.eclipse.slm.resource_management.common.exceptions.InvalidActionDefinitionException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotCreatedException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceRuntimeException;
import org.eclipse.slm.resource_management.common.ports.ICapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.persistence.ClusterCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.capabilities.exceptions.CapabilityNotFoundException;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityFilter;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceDTO;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceMapper;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityServiceQueryService;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.eclipse.slm.resource_management.features.capabilities.persistence.DeviceCapabilityServicePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Component
public class CapabilitiesManager implements ICapabilitiesManager {
    private final static Logger LOG = LoggerFactory.getLogger(CapabilitiesManager.class);

    private final CapabilityServiceQueryService capabilityServiceQueryService;
    private final DeviceCapabilityServicePersistence deviceCapabilityServicePersistence;
    private final CapabilityJpaRepository capabilityJpaRepository;
    private final ClusterCapabilityServicePersistence clusterCapabilityServicePersistence;

    @Autowired
    public CapabilitiesManager(
        CapabilityServiceQueryService capabilityServiceQueryService,
        DeviceCapabilityServicePersistence deviceCapabilityServicePersistence,
        ClusterCapabilityServicePersistence clusterCapabilityServicePersistence,
        CapabilityJpaRepository capabilityJpaRepository
    ) {
        this.deviceCapabilityServicePersistence = deviceCapabilityServicePersistence;
        this.clusterCapabilityServicePersistence = clusterCapabilityServicePersistence;
        this.capabilityServiceQueryService = capabilityServiceQueryService;
        this.capabilityJpaRepository = capabilityJpaRepository;
    }

    public List<Capability> getCapabilities() {
        return capabilityJpaRepository.findAll();
    }

    public List<Capability> getCapabilities(Optional<CapabilityFilter> capabilityFilter) {
        List<Capability> capabilitiesList = this.getCapabilities();

        if (capabilityFilter.isPresent()) {
            if (capabilityFilter.get().getCapabilityId() != null) {
                capabilitiesList = capabilitiesList.stream()
                        .filter(c -> c.getId().equals(capabilityFilter.get().getCapabilityId()))
                        .collect(Collectors.toList());
            }

            if (capabilityFilter.get().getCapabilityHostType() != null) {
                Predicate<Capability> filterCapabilities =
                        capabilityFilter.get().getCapabilityHostType().equals(CapabilityFilter.CapabilityHostType.DEVICE) ?
                                c -> c.getClusterMemberTypes().size() == 0 :
                                c -> c.getClusterMemberTypes().size() > 0;

                capabilitiesList = capabilitiesList
                        .stream()
                        .filter(filterCapabilities)
                        .collect(Collectors.toList());
            }
        }

        return capabilitiesList;
    }

    public Optional<Capability> getCapabilityByName(String name) {
        return getCapabilities().stream()
                .filter(c -> c.getName().equals(name)).findFirst();
    }

    public Capability getCapabilityByIdOrThrow(UUID capabilityId) {
        return getCapabilities().stream()
                .filter(c -> c.getId().equals(capabilityId)).findFirst()
                .orElseThrow(() -> new CapabilityNotFoundException(capabilityId));

    }

    /**
     * Validates the actions of the capability and stores it. Nothing is registered elsewhere: the ansible_service
     * fetches the repository when a job runs.
     *
     * @throws InvalidActionDefinitionException if an action is missing or invalid (HTTP 400)
     * @throws org.eclipse.slm.resource_management.features.capabilities.exceptions.InvalidPlaybookContractException
     *         if the capability has Ansible actions but declares no or an unsupported playbook contract (HTTP 422)
     */
    public void addCapability(Capability capability)
            throws ResourceNotFoundException, IllegalAccessException, ResourceNotCreatedException, JacksonException, ResourceRuntimeException {
        validateActions(capability);
        PlaybookContractValidator.validate(capability.getName(), capability.getPlaybookContract(),
                capability.getActions().values());
        capabilityJpaRepository.save(capability);
    }

    private static void validateActions(Capability capability) {
        capability.getActions().forEach((actionType, action) -> {
            var actionName = actionType + " action";
            if (action == null) {
                throw new InvalidActionDefinitionException("Invalid " + actionName + ": action must not be null");
            }
            if (action instanceof AnsibleAction ansibleAction) {
                AnsibleActionValidator.validate(actionName, ansibleAction.getRepo(), ansibleAction.getRef(),
                        ansibleAction.getPlaybook(), ansibleAction.getConnectionTypes(), ansibleAction.getTimeoutMinutes());
                AnsibleActionValidator.validateImages(actionName, ansibleAction.getImages());
            }
        });
    }

    public boolean deleteCapability(UUID capabilityId) {
        var capabilityOptional = this.capabilityJpaRepository.findById(capabilityId);
        if (capabilityOptional.isPresent()) {
            deleteCapability(capabilityOptional.get());
            return true;
        }
        else {
            return false;
        }
    }

    private void deleteCapability(Capability capability) {
        this.deviceCapabilityServicePersistence.removeCapabilityServiceFromAllResources(
                capability
        );
        this.capabilityJpaRepository.delete(capability);
        LOG.info("Capability with id '" + capability.getId()  + "' deleted");
    }

    public List<CapabilityServiceDTO> getAllCapabilityServices(JwtAuthenticationToken jwtAuthenticationToken) throws ResourceNotFoundException {
        try {
            var capabilityServicesOfResource = this.capabilityServiceQueryService.getCapabilityServices();
            var dtos = CapabilityServiceMapper.INSTANCE.toDtoList(capabilityServicesOfResource);

            return dtos;
        }
        catch (Exception e) {
            LOG.error("Failed to get all capability services: " + e);
            return List.of();
        }
    }

    public List<CapabilityServiceDTO> getCapabilityServicesOfResource(UUID resourceId) throws ResourceNotFoundException {
        try {
            var capabilityServicesOfResource = this.capabilityServiceQueryService.getCapabilityServicesOfResource(resourceId);
            var dtos = CapabilityServiceMapper.INSTANCE.toDtoList(capabilityServicesOfResource);

            return dtos;
        }
        catch (Exception e) {
            LOG.error("Failed to get capability services of resource: " + resourceId, e);
            return List.of();
        }
    }

    public boolean isCapabilityInstalledOnResource(UUID resourceId, UUID capabilityId) {
        var capabilityServicesOfResource = this.getCapabilityServicesOfResource(resourceId);
        var capabilityOptional = capabilityServicesOfResource.stream()
                .filter(cs -> cs.getCapabilityId().equals(capabilityId))
                .findAny();

        return capabilityOptional.isPresent();
    }

    //region ICapabilitiesService
    @Override
    public List<UUID> getCapabilityServiceIdsOfResource(UUID resourceId) throws ResourceNotFoundException {
        var capabilityServiceIds = this.getCapabilityServicesOfResource(resourceId)
                .stream()
                .map(CapabilityServiceDTO::getId)
                .toList();

        return capabilityServiceIds;
    }

    @Override
    public boolean isResourceClusterMember(UUID resourceId) throws ResourceNotFoundException {
        return !this.clusterCapabilityServicePersistence.getServicesOfResource(resourceId).isEmpty();
    }

    @Override
    public Map<UUID, List<UUID>> getCapabilityServiceIdsOfResources(Collection<UUID> resourceIds) {
        return this.capabilityServiceQueryService.getCapabilityServiceIdsOfResources(resourceIds);
    }

    @Override
    public Set<UUID> getClusterMembers(Collection<UUID> resourceIds) {
        return this.clusterCapabilityServicePersistence.getMembersAmong(resourceIds);
    }
    //endregion ICapabilitiesService
}
