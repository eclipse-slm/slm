package org.eclipse.slm.resource_management.common.resources;

import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultLangStringTextType;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultMultiLanguageProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;
import org.eclipse.slm.resource_management.common.aas.ShellNotFoundException;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.adapters.ResourcesVaultClient;
import org.eclipse.slm.resource_management.common.aas.ResourcesAasHandler;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3;
import org.eclipse.slm.resource_management.common.exceptions.ResourceDefinitionException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceRuntimeException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.ports.ICapabilitiesManager;
import org.eclipse.slm.resource_management.common.location.LocationJpaRepository;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.search.ResourceAasChangedEvent;
import org.eclipse.slm.resource_management.common.resources.search.ResourceSearchDataRepository;
import org.eclipse.slm.resource_management.common.resources.search.ResourceSearchDataUpdater;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

@Component
public class ResourcesManagerImpl implements ResourcesManager, ResourceUpdatedListener {
    private final static Logger LOG = LoggerFactory.getLogger(ResourcesManagerImpl.class);

    private final ResourceJpaRepository resourceJpaRepository;
    private final AccessControlService accessControlService;
    private final ResourcesVaultClient resourcesVaultClient;

    private final Optional<ICapabilitiesManager> capabilitiesService;

    private final LocationJpaRepository locationJpaRepository;

    private final ApplicationEventPublisher applicationEventPublisher;

    private final ResourcesAasHandler resourcesAasHandler;

    private final ResourceEventMessageSender resourceEventMessageSender;

    private final RemoteAccessManager remoteAccessManager;

    private final ResourceSearchDataRepository resourceSearchDataRepository;

    @Autowired
    public ResourcesManagerImpl(
            ResourceJpaRepository resourceJpaRepository,
            AccessControlService accessControlService,
            ResourcesVaultClient resourcesVaultClient,
            Optional<ICapabilitiesManager> capabilitiesService,
            LocationJpaRepository locationJpaRepository,
            ApplicationEventPublisher applicationEventPublisher, ResourcesAasHandler resourcesAasHandler,
            ResourceEventMessageSender resourceEventMessageSender,
            RemoteAccessManager remoteAccessManager,
            ResourceSearchDataRepository resourceSearchDataRepository
    ) {
        this.resourceSearchDataRepository = resourceSearchDataRepository;
        this.resourceJpaRepository = resourceJpaRepository;
        this.accessControlService = accessControlService;
        this.resourcesVaultClient = resourcesVaultClient;
        this.capabilitiesService = capabilitiesService;
        this.locationJpaRepository = locationJpaRepository;
        this.applicationEventPublisher = applicationEventPublisher;
        this.resourcesAasHandler = resourcesAasHandler;
        this.resourceEventMessageSender = resourceEventMessageSender;
        this.remoteAccessManager = remoteAccessManager;
        this.remoteAccessManager.registerResourceUpdatedListener(this);
    }

    @Override
    public List<BasicResource> getResources(UserContext userContext) throws ResourceNotFoundException, ResourceRuntimeException {
        return this.getResources(userContext, AccessMode.WRITE);
    }

    @Override
    public List<BasicResource> getResources(UserContext userContext, AccessMode mode) throws ResourceNotFoundException, ResourceRuntimeException {
        try {
            var accessibleIds = accessControlService.getAccessibleObjectIds(
                    userContext, AccessControlObjectType.RESOURCE, mode);
            List<BasicResource> resources = accessibleIds
                    .map(resourceJpaRepository::findByIdIn)
                    .orElseGet(resourceJpaRepository::findAll);

            // remove resource if cluster // ToDo: clusters - include a more specific property to differentiate between cluster/non-clusters
            resources.removeIf(r -> r.getIp() != null && r.getIp().contains("-cluster"));
            this.addDetailsToResources(resources, userContext);

            return resources;
        } catch (Exception e) {
            LOG.error("Failed to get resources: {}", e.getMessage(), e);
            throw new ResourceRuntimeException("Failed to get resources:" + e.getMessage(), e);
        }
    }

    @Override
    public Optional<BasicResource> getResourceById(UUID resourceId, UserContext userContext) throws ResourceRuntimeException {
        return this.getResourceById(resourceId, userContext, AccessMode.WRITE);
    }

    @Override
    public Optional<BasicResource> getResourceById(UUID resourceId, UserContext userContext, AccessMode mode) throws ResourceRuntimeException {
        try {
            return Optional.of(this.getResourceByIdOrThrow(resourceId, userContext, mode));
        } catch (ResourceNotFoundException e) {
            return Optional.empty();
        }
    }


    public BasicResource getResourceByIdOrThrow(UUID resourceId, UserContext userContext) throws ResourceRuntimeException, ResourceNotFoundException {
        return this.getResourceByIdOrThrow(resourceId, userContext, AccessMode.WRITE);
    }

    private BasicResource getResourceByIdOrThrow(UUID resourceId, UserContext userContext, AccessMode mode) throws ResourceRuntimeException, ResourceNotFoundException {
        var hasAccess = mode == AccessMode.WRITE
                ? accessControlService.hasAccess(AccessControlObjectType.RESOURCE, resourceId, userContext)
                : accessControlService.hasAccess(AccessControlObjectType.RESOURCE, resourceId, userContext, mode);
        if (!hasAccess) {
            throw new ResourceNotFoundException(resourceId);
        }
        var resource = resourceJpaRepository.findById(resourceId)
                .orElseThrow(() -> new ResourceNotFoundException(resourceId));
        return this.addDetailsToResource(resource, userContext);
    }

    private BasicResource addDetailsToResource(BasicResource resource, UserContext userContext) {
        if (this.capabilitiesService.isPresent()) {
            var capabilityServicesIds = this.capabilitiesService.get().getCapabilityServiceIdsOfResource(resource.getId());
            resource.setCapabilityServiceIds(capabilityServicesIds);

            var isClusterMember = this.capabilitiesService.get().isResourceClusterMember(resource.getId());
            resource.setClusterMember(isClusterMember);
        }

        // Only the remote accesses the user may see (each has its own policy, e.g. with another owner group)
        var remoteAccessServicesIds = this.remoteAccessManager.getRemoteAccessIdsOfResource(resource.getId());
        var accessibleRemoteAccessIds = this.accessControlService.getAccessibleObjectIds(
                userContext, AccessControlObjectType.REMOTE_ACCESS);
        if (accessibleRemoteAccessIds.isPresent()) {
            remoteAccessServicesIds = remoteAccessServicesIds.stream()
                    .filter(accessibleRemoteAccessIds.get()::contains)
                    .collect(Collectors.toList());
        }
        resource.setRemoteAccessIds(remoteAccessServicesIds);

        return resource;
    }

    /** As {@link #addDetailsToResource}, with a fixed number of queries for all resources. */
    private void addDetailsToResources(List<BasicResource> resources, UserContext userContext) {
        if (resources.isEmpty()) {
            return;
        }
        var ids = resources.stream().map(BasicResource::getId).toList();
        var capabilityServiceIds = this.capabilitiesService.map(c -> c.getCapabilityServiceIdsOfResources(ids)).orElse(Map.of());
        var clusterMembers = this.capabilitiesService.map(c -> c.getClusterMembers(ids)).orElse(Set.of());
        var remoteAccessIds = this.remoteAccessManager.getRemoteAccessIdsOfResources(ids);
        // empty: an admin, who may see every remote access
        var accessibleRemoteAccessIds = this.accessControlService.getAccessibleObjectIds(
                userContext, AccessControlObjectType.REMOTE_ACCESS);
        for (var resource : resources) {
            resource.setCapabilityServiceIds(capabilityServiceIds.getOrDefault(resource.getId(), List.of()));
            resource.setClusterMember(clusterMembers.contains(resource.getId()));
            resource.setRemoteAccessIds(remoteAccessIds.getOrDefault(resource.getId(), List.of()).stream()
                    .filter(id -> accessibleRemoteAccessIds.isEmpty() || accessibleRemoteAccessIds.get().contains(id))
                    .toList());
        }
    }

    public BasicResource createResource(
            UUID resourceId,
            String assetId,
            String resourceHostname,
            String resourceIp,
            String firmwareVersion,
            String driverId,
            DigitalNameplateV3 digitalNameplateV3,
            String fullPathOwnerGroupId
    ) throws ResourceNotFoundException, ResourceRuntimeException, ResourceDefinitionException {
        // Validated before anything is stored: an invalid definition is a client error (400) and must not leave a
        // partially created resource behind
        if (resourceHostname == null || resourceHostname.isBlank()) {
            throw new ResourceDefinitionException("Resource hostname cannot be null or empty");
        }
        if (resourceIp == null || resourceIp.isBlank()) {
            throw new ResourceDefinitionException("Resource IP cannot be null or empty");
        }
        if (digitalNameplateV3 == null) {
            throw new ResourceDefinitionException("Digital nameplate (digitalNameplateV3) of resource cannot be null");
        }
        if (fullPathOwnerGroupId == null || fullPathOwnerGroupId.isBlank()) {
            throw new ResourceDefinitionException("Owner group (fullPathOwnerGroupId) of resource cannot be null or empty");
        }
        // Checked before anything is stored: the Vault policy of the secrets of the resource is assigned to the Vault
        // group of the owner group, without it the creation would fail half way
        if (!this.resourcesVaultClient.ownerGroupHasVaultGroup(fullPathOwnerGroupId)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Owner group '" + fullPathOwnerGroupId
                    + "' cannot own resources: it has no Vault group (shared groups must be created with the user group"
                    + " API of the platform management)");
        }
        // Creating is not updating: the owner group of an existing resource must not be extended by another caller
        if (this.resourceJpaRepository.existsById(resourceId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Resource [id='" + resourceId + "'] already exists");
        }

        try {
            if (driverId == null) {
                driverId = "N/A";
            }

            var resource = new BasicResource(resourceId, resourceHostname, resourceIp);
            assetId = digitalNameplateV3.getUriOfTheProduct();
            resource.setAssetId(assetId);
            resource.setFirmwareVersion(firmwareVersion);
            resource.setDriverId(driverId);
            resource.setVaultPath(this.resourcesVaultClient.createVaultPath(resourceId, fullPathOwnerGroupId));
            resource = this.resourceJpaRepository.save(resource);
            this.accessControlService.createSingleObjectPolicy(
                    "resource_" + resource.getId(),
                    fullPathOwnerGroupId,
                    AccessControlObjectType.RESOURCE,
                    resource.getId());

            this.resourcesVaultClient.createIntermediateCertificateAuthority(resource.getId(), resource.getIp(), resource.getHostname());

            this.resourcesAasHandler.createResourceAasAndSubmodels(resource, digitalNameplateV3);
            this.resourceSearchDataRepository.save(ResourceSearchDataUpdater.initial(resource.getId(), digitalNameplateV3));
            this.applicationEventPublisher.publishEvent(new ResourceAasChangedEvent(resource.getId(), true));

            this.resourceEventMessageSender.sendMessage(resource, ResourceEventType.CREATED, Set.of(fullPathOwnerGroupId));

            return resource;
        }
        catch (Exception e) {
            LOG.error("Failed to add resource: {}", e.getMessage(), e);
            throw new ResourceRuntimeException("Failed to add resource: " + e.getMessage(), e);
        }
    }

    public void deleteResource(UUID resourceId, UserContext userContext) throws ResourceNotFoundException, ResourceRuntimeException {
        try {
            var resource = this.getResourceByIdOrThrow(resourceId, userContext);
            // deleting a cluster member would leave the cluster with a member that no longer exists
            if (resource.getClusterMember()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Resource [id='" + resourceId
                        + "'] is a member of a cluster: remove it from the cluster or delete the cluster first");
            }

            for (var remoteAccessServiceId : resource.getRemoteAccessIds()) {
                this.remoteAccessManager.deleteRemoteAccessById(resourceId, remoteAccessServiceId, userContext.getAccessToken(), false);
            }

            var ownerGroups = accessControlService.getSubjectsForObject(AccessControlObjectType.RESOURCE, resourceId);
            this.resourceJpaRepository.deleteById(resourceId);
            this.accessControlService.removeObjectFromAllPolicies(
                    AccessControlObjectType.RESOURCE, resourceId);
            this.resourcesVaultClient.removeSecretsForResource(resource.getVaultPath());
            this.resourcesVaultClient.removeIntermediateCertificateAuthority(resource.getId());

            this.resourceEventMessageSender.sendMessage(resource, ResourceEventType.DELETED, ownerGroups);
            this.applicationEventPublisher.publishEvent(new ResourceEvent(this, resourceId, ResourceEvent.Operation.DELETE));
        } catch (ShellNotFoundException ignored) {
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResourceRuntimeException("Failed to delete resource: " + e.getMessage(), e);
        }
    }

    @Override
    public void setLocationOfResource(UUID resourceId, UUID locationId, UserContext userContext)  {
        this.getResourceByIdOrThrow(resourceId, userContext); // check if resource exists and use has access - exception will be thrown if not
        // null: remove the location
        if (locationId != null && !locationJpaRepository.existsById(locationId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Location '" + locationId + "' not found");
        }
        var resource = resourceJpaRepository.findById(resourceId).orElseThrow();
        resource.setLocationId(locationId);
        resourceJpaRepository.save(resource);
        this.applicationEventPublisher.publishEvent(new ResourceLocationsChangedEvent(List.of(resourceId)));
    }

    private String getVaultPath(UUID resourceId) {
        return this.resourceJpaRepository.findById(resourceId).map(BasicResource::getVaultPath)
                .orElseThrow(() -> new ResourceRuntimeException("Resource '" + resourceId + "' has no path for secrets"));
    }

    @Override
    public String getConnectionParametersOfResource(UUID resourceId) {
        var kvContent = this.resourcesVaultClient.getSecretsForResource(this.getVaultPath(resourceId), "ConnectionParameters");
        var connectionParametersContent = kvContent.get("ConnectionParameters");

        return connectionParametersContent;
    }

    @Override
    public void setConnectionParametersOfResource(UUID resourceId, String connectionParameters) {
        this.resourcesVaultClient.addSecretsForResource(this.getVaultPath(resourceId), "ConnectionParameters", Map.of("ConnectionParameters", connectionParameters));
    }

    @Override
    public void setFirmwareVersionOfResource(UUID resourceId, String firmwareVersion) {
        resourceJpaRepository.findById(resourceId).ifPresentOrElse(
            (resource) -> {
                resource.setFirmwareVersion(firmwareVersion);
                resourceJpaRepository.save(resource);
                this.applicationEventPublisher.publishEvent(new ResourceAasChangedEvent(resourceId));
            },
            () -> LOG.error("Resource with id: " + resourceId
                    + " not found. Cannot set firmware version."));
    }

    @Override
    public void updateResource(UUID resourceId, ResourceUpdateRequest updateResourceRequest, UserContext userContext)
            throws ResourceNotFoundException, ResourceRuntimeException {
        var resource = this.getResourceByIdOrThrow(resourceId, userContext); // check if resource exists and use has access - exception will be thrown if not

        // TODO: Improve update of AAS Nameplate Submodel information - currently each property is updated separately and this class needs to know about the
        //  structure of the Nameplate Submodel. Maybe implement a method in the ResourcesAasHandler that takes care of updating the Nameplate Submodel based
        //  on the provided ResourceUpdateRequest
        if (updateResourceRequest.getProduct() != null) {
            var updatedSubmodelElement = new DefaultMultiLanguageProperty.Builder()
                    .idShort("ManufacturerProductDesignation")
                    .value(new DefaultLangStringTextType.Builder()
                                    .language("en")
                                    .text(updateResourceRequest.getProduct())
                            .build()
                    ).build();
            resourcesAasHandler.updateSubmodelElementOfResourceAasSubmodel(
                    resourceId,
                    "Nameplate",
                    "ManufacturerProductDesignation",
                    updatedSubmodelElement);
        }
        if (updateResourceRequest.getVendor() != null) {
            var updatedSubmodelElement = new DefaultMultiLanguageProperty.Builder()
                    .idShort("ManufacturerName")
                    .value(new DefaultLangStringTextType.Builder()
                            .language("en")
                            .text(updateResourceRequest.getVendor())
                            .build()
                    ).build();
            resourcesAasHandler.updateSubmodelElementOfResourceAasSubmodel(
                    resourceId,
                    "Nameplate",
                    "ManufacturerName",
                    updatedSubmodelElement);
        }
        if (updateResourceRequest.getAssetId() != null) {
            var updatedSubmodelElement = new DefaultProperty.Builder()
                    .idShort("URIOfTheProduct")
                    .valueType(DataTypeDefXsd.STRING)
                    .value(updateResourceRequest.getAssetId())
                    .build();
            resourcesAasHandler.updateSubmodelElementOfResourceAasSubmodel(
                    resourceId,
                    "Nameplate",
                    "URIOfTheProduct",
                    updatedSubmodelElement);
        }

        var updateRequired = false;
        if (updateResourceRequest.getHostname() != null) {
            resource.setHostname(updateResourceRequest.getHostname());
            updateRequired = true;
        }
        if (updateResourceRequest.getIp() != null) {
            resource.setIp(updateResourceRequest.getIp());
            updateRequired = true;
        }
        if (updateRequired) {
            this.resourceJpaRepository.save(resource);
        }

        this.onResourceUpdated(resourceId, userContext);
    }

    //region ResourceUpdatedListener
    @Override
    public void onResourceUpdated(UUID resourceId, UserContext userContext) {
        var resource = this.getResourceByIdOrThrow(resourceId, userContext);
        var ownerGroups = accessControlService.getSubjectsForObject(AccessControlObjectType.RESOURCE, resourceId);
        this.resourceEventMessageSender.sendMessage(resource, ResourceEventType.UPDATED, ownerGroups);
    }
    //endregion ResourceUpdatedListener

    @Override
    public Set<String> getOwnerGroupsOfResource(UUID resourceId) {
        return accessControlService.getSubjectsForObject(AccessControlObjectType.RESOURCE, resourceId,
                org.eclipse.slm.common.access.AccessLevel.OWNER);
    }
}
