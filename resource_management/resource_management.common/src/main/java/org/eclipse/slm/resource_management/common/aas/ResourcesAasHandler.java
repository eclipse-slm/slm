package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.*;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import feign.RetryableException;
import org.eclipse.slm.aas.clients.core.error.AasClientException;
import org.eclipse.slm.aas.clients.core.auth.AuthRequestInterceptor;
import org.eclipse.slm.aas.clients.submodelservice.SubmodelElementNotFoundException;
import org.eclipse.slm.aas.clients.submodelservice.SubmodelEndpoints;
import org.eclipse.slm.aas.submodeltemplates.IDTASubmodelTemplates;
import org.eclipse.slm.resource_management.common.aas.ShellNotFoundException;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClient;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClientFactory;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.resource_management.common.aas.submodels.deviceinfo.DeviceInfoSubmodel;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3Submodel;
import org.eclipse.slm.resource_management.common.resources.ResourceEvent;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.search.ResourceAasChangedEvent;
import org.eclipse.slm.resource_management.common.resources.search.ResourceSearchData;
import org.eclipse.slm.resource_management.common.resources.search.ResourceSearchDataRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Qualifier;

import java.net.URI;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class ResourcesAasHandler implements ApplicationListener<ResourceEvent> {

    private final Logger LOG = LoggerFactory.getLogger(ResourcesAasHandler.class);

    private final AasRegistryClient aasRegistryClient;

    private final AasRepositoryClient aasRepositoryClient;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final SubmodelRepositoryClient submodelRepositoryClient;

    private final ResourceJpaRepository resourceJpaRepository;

    private final AasEndpoint resourcesEndpoint;

    private final String externalUrl;

    private final ResourceSearchDataRepository searchDataRepository;

    private final ApplicationEventPublisher events;

    public static final String SUBMODEL_PLATFORM_RESOURCES_ID_SHORT = "PlatformResources";
    public static final String SEMANTIC_ID_PLATFORM_RESOURCES_VALUE = "https://eclipse.dev/slm/aas/sm/PlatformResources";

    public static final Reference SEMANTIC_ID_PLATFORM_RESOURCES = new DefaultReference.Builder()
            .type(ReferenceTypes.EXTERNAL_REFERENCE)
            .keys(Collections.singletonList(
            new DefaultKey.Builder()
                            .value(SEMANTIC_ID_PLATFORM_RESOURCES_VALUE)
                            .type(KeyTypes.GLOBAL_REFERENCE)
                            .build()))
            .build();


    public ResourcesAasHandler(AasRegistryClientFactory aasRegistryClientFactory,
                               AasRepositoryClientFactory aasRepositoryClientFactory,
                               SubmodelRegistryClientFactory submodelRegistryClientFactory,
                               SubmodelRepositoryClientFactory submodelRepositoryClientFactory,
                               ResourceJpaRepository resourceJpaRepository,
                               @Qualifier("resourcesEndpoint") AasEndpoint resourcesEndpoint,
                               @Value("${deployment.url}") String externalUrl,
                               ResourceSearchDataRepository searchDataRepository,
                               ApplicationEventPublisher events) {
        this.aasRegistryClient = AasClientSupport.aasRegistryClient(aasRegistryClientFactory);
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.submodelRepositoryClient = AasClientSupport.submodelRepositoryClient(submodelRepositoryClientFactory);
        this.resourceJpaRepository = resourceJpaRepository;
        this.resourcesEndpoint = resourcesEndpoint;
        this.externalUrl = externalUrl;
        this.searchDataRepository = searchDataRepository;
        this.events = events;
    }

    /**
     * Creates missing AAS of the resources. In the background: with thousands of resources this takes minutes, during
     * which the service would not be available.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void init() {
        Thread.ofPlatform().daemon().name("resource-aas-init").start(this::createMissingAas);
    }

    void createMissingAas() {
        try {
            var created = 0;
            for (var resource : resourceJpaRepository.findAll()) {
                // This takes minutes with many resources, some may have been deleted meanwhile
                if (!resourceJpaRepository.existsById(resource.getId())) {
                    continue;
                }
                var searchData = searchDataRepository.findById(resource.getId());
                var digitalNameplateV3 = new DigitalNameplateV3.Builder(
                        resource.getAssetId() == null ? "N/A" : resource.getAssetId(),
                        searchData.map(ResourceSearchData::getManufacturer).orElse("N/A"),
                        searchData.map(ResourceSearchData::getProduct).orElse("N/A"),
                        "N/A").build();
                if (this.createResourceAasAndSubmodels(resource, digitalNameplateV3)) {
                    created++;
                }
            }
            if (created > 0) {
                LOG.info("Created the missing AAS of {} resources", created);
                this.events.publishEvent(new ResourceShellsCreatedEvent(created));
            }
        } catch (RuntimeException e) {
            LOG.error("Creating the missing AAS of the resources failed: {}", e.getMessage(), e);
        }
    }

    public Optional<AssetAdministrationShellDescriptor> getResourceAasDescriptor(UUID resourceId) {
        try {
            var aasDescriptorOptional = this.aasRegistryClient.findShellDescriptor(
                    ResourceAas.createAasIdFromResourceId(resourceId));
            return aasDescriptorOptional;
        } catch (Exception e) {
            LOG.error(e.getMessage());
            return Optional.empty();
        }
    }

    private String getResourcesSubmodelUrl(String submodelId) {
        return this.resourcesEndpoint.submodelUrl(URI.create(this.externalUrl), Map.of(), submodelId);
    }

    /** @return whether the resource had no AAS yet */
    public boolean createResourceAasAndSubmodels(BasicResource resource, DigitalNameplateV3 digitalNameplateV3) {
        try {
            // Create AAS if it does not exist
            AssetAdministrationShell resourceAAS;
            var resourceAASOptional = this.aasRepositoryClient.findShell(ResourceAas.createAasIdFromResourceId(resource.getId()));
            if (resourceAASOptional.isEmpty()) {
                resourceAAS = new ResourceAas(resource);
                this.aasRepositoryClient.upsertShell(resourceAAS);
            }
            else {
                resourceAAS = resourceAASOptional.get();
            }

            // Create submodel DigitalNameplate (if it does not exist)
            var digitalNameplateSubmodelExists = new AtomicBoolean(false);
            for (var submodelRef : resourceAAS.getSubmodels()) {
                var submodelId = submodelRef.getKeys().get(0).getValue();
                var optionalSubmodelDescriptor = this.submodelRegistryClient.findSubmodelDescriptor(submodelId);
                optionalSubmodelDescriptor.ifPresent(submodelDescriptor -> {
                    if (submodelDescriptor.getSemanticId() != null && !submodelDescriptor.getSemanticId().getKeys().isEmpty()) {
                        var semanticId = submodelDescriptor.getSemanticId().getKeys().get(0).getValue();
                        if (semanticId.equals(IDTASubmodelTemplates.NAMEPLATE_V2_SUBMODEL_SEMANTIC_ID)
                                || semanticId.equals(IDTASubmodelTemplates.NAMEPLATE_V3_SUBMODEL_SEMANTIC_ID)) {
                            digitalNameplateSubmodelExists.set(true);
                            LOG.info("DigitalNameplate submodel [id='{}'] already exists for resource [id='{}'], skipping creation",
                                    submodelId, resource.getId());
                        }
                    }
                });
            }

            if (!digitalNameplateSubmodelExists.get()) {
                var digitalNameplateSubmodelId = DigitalNameplateV3Submodel.SUBMODEL_IDSHORT + "-" + resource.getId();
                LOG.info("Creating DigitalNameplate submodel [id='{}'] for resource [id='{}']", digitalNameplateSubmodelId, resource.getId());
                var digitalNameplateSubmodel = new DigitalNameplateV3Submodel(digitalNameplateSubmodelId, digitalNameplateV3);
                this.submodelRepositoryClient.upsertSubmodel(digitalNameplateSubmodel);
                AasClientSupport.addSubmodelReference(this.aasRepositoryClient, resourceAAS.getId(), digitalNameplateSubmodelId);
            }

            // The submodel PlatformResources is registered by prometheus-aas (it serves it)

            // Create submodel DeviceInfo
            var deviceInfoSubmodelId =  DeviceInfoSubmodel.SUBMODEL_ID_SHORT + "-" + resource.getId();
            var deviceInfoSubmodelUrl = this.getResourcesSubmodelUrl(deviceInfoSubmodelId);
            AasClientSupport.addSubmodelReference(this.aasRepositoryClient, resourceAAS.getId(), deviceInfoSubmodelId);
            AasClientSupport.registerSubmodel(this.submodelRegistryClient,
                    deviceInfoSubmodelUrl,
                    deviceInfoSubmodelId,
                    DeviceInfoSubmodel.SUBMODEL_ID_SHORT,
                    DeviceInfoSubmodel.SEMANTIC_ID_VALUE);
            return resourceAASOptional.isEmpty();
        }
        catch (AasClientException | RetryableException e) {
            LOG.error("Unable to create AAS and submodels for resource [id='" + resource.getId() + "']: " + e.getMessage(), e);
            return false;
        }
    }

    private void deleteResourceAasAndSubmodels (UUID resourceId) {
        try {
            var resourceAasId = ResourceAas.createAasIdFromResourceId(resourceId);
            var resourceAasOptional = aasRepositoryClient.findShell(resourceAasId);
            if (resourceAasOptional.isEmpty()) {
                LOG.error("Resource AAS with ID {} not found", resourceAasId);
                throw new ShellNotFoundException(resourceAasId);
            }
            var resourceAas = resourceAasOptional.get();

            for (var submodelRef : resourceAas.getSubmodels()) {
                if (submodelRef.getKeys().get(0).getType().equals(KeyTypes.SUBMODEL)) {
                    var submodelId = submodelRef.getKeys().get(0).getValue();

                    var submodelDescriptorOptional = this.submodelRegistryClient.findSubmodelDescriptor(submodelId);
                    if (submodelDescriptorOptional.isPresent()) {
                        var endpoint = submodelDescriptorOptional.get().getEndpoints().get(0).getProtocolInformation().getHref();

                        if (isHostedInSubmodelRepository(endpoint)) {
                            LOG.info("Deleting submodel [id='{}'] from submodel repository (registry endpoint='{}')", submodelId, endpoint);
                            try {
                                this.submodelRepositoryClient.deleteSubmodel(submodelId);
                            } catch (AasClientException | RetryableException e) {
                                LOG.error("Unable to delete submodel [id='" + submodelId + "']: " + e.getMessage());
                            }
                        }
                        else {
                            try {
                                LOG.info("Unregistering externally hosted submodel [id='{}'] (registry endpoint='{}')", submodelId, endpoint);
                                this.submodelRegistryClient.deleteSubmodelDescriptor(submodelId);
                            } catch (AasClientException | RetryableException e) {
                                LOG.error("Unable to unregister submodel [id='" + submodelId + "']: " + e.getMessage());
                            }
                        }
                    }
                    // If submodel descriptor was not found try to delete submodel in the default submodel repository
                    else {
                        try {
                            LOG.info("No descriptor found in registry for submodel [id='{}'], deleting it from default submodel repository", submodelId);
                            this.submodelRepositoryClient.deleteSubmodel(submodelId);
                        }
                        catch (Exception e) {
                            LOG.warn("Unable to cleanup submodel [id='{}'] in default submodel repository: {}", submodelId, e.getMessage(), e);
                        }
                    }
                }
            }
            this.aasRepositoryClient.deleteShell(resourceAasId);
            LOG.info("Deleted resource AAS [id='{}'] and cleaned up its submodels", resourceAasId);
        } catch (Exception e) {
            LOG.error("Failed to delete AAS and submodels for resource [id='{}']: {}", resourceId, e.getMessage(), e);
            throw new RuntimeException(e);
        }
    }

    /**
     * Determines whether a submodel is physically stored in the (BaSyx) submodel repository by comparing the
     * <em>path</em> of the registered endpoint with the submodel repository path.
     * <p>
     * The comparison is intentionally path-based: the endpoint auto-registered by the submodel repository uses
     * the externally reachable host/scheme/port, which differs from the internally configured submodel repository
     * URL used by this service. A full-URL comparison therefore misclassifies repository-hosted submodels (e.g. the
     * Digital Nameplate) as externally hosted, which would only unregister them instead of deleting their data -
     * leaving orphaned submodel data behind.
     */
    private boolean isHostedInSubmodelRepository(String endpoint) {
        return AasClientSupport.isHostedInRepository(endpoint, this.submodelRepositoryClient.baseUrl());
    }

    public void updateSubmodelElementOfResourceAasSubmodel(UUID resourceId, String submodelIdShort, String submodelElementIdShortPath, SubmodelElement submodelElement) {
        try {
            var resourceAASOptional = this.aasRepositoryClient.findShell(ResourceAas.createAasIdFromResourceId(resourceId));

            if (resourceAASOptional.isPresent()) {
                for (var submodelRef : resourceAASOptional.get().getSubmodels()) {
                    if (submodelRef.getKeys().get(0).getType().equals(KeyTypes.SUBMODEL)) {
                        var submodelId = submodelRef.getKeys().get(0).getValue();

                        var submodelDescriptorOptional = this.submodelRegistryClient.findSubmodelDescriptor(submodelId);
                        if (submodelDescriptorOptional.isPresent()) {
                            if (submodelDescriptorOptional.get().getIdShort().equals(submodelIdShort)) {
                                // A submodel of our own repository is written internally: its descriptor holds the
                                // external URL, where Traefik rejects requests without a token
                                var endpoint = submodelDescriptorOptional.get().getEndpoints().get(0).getProtocolInformation().getHref();
                                var submodelServiceClient = isHostedInSubmodelRepository(endpoint)
                                        ? this.submodelRepositoryClient.submodel(submodelId)
                                        : SubmodelEndpoints.forDescriptor(submodelDescriptorOptional.get(), (AuthRequestInterceptor) null);

                                try {
                                    submodelServiceClient.putSubmodelElement(submodelElementIdShortPath, submodelElement);
                                } catch (SubmodelElementNotFoundException e) {
                                    var lastDot = submodelElementIdShortPath.lastIndexOf('.');
                                    if (lastDot < 0) {
                                        submodelServiceClient.postSubmodelElement(submodelElement);
                                    } else {
                                        submodelServiceClient.postSubmodelElement(
                                                submodelElementIdShortPath.substring(0, lastDot), submodelElement);
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                throw new ShellNotFoundException(ResourceAas.createAasIdFromResourceId(resourceId));
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        this.events.publishEvent(new ResourceAasChangedEvent(resourceId));
    }


    @Override
    public void onApplicationEvent(ResourceEvent resourceEvent) {
        switch (resourceEvent.getOperation()) {
            case CREATE -> {
                // Handled in ResourcesManager.addExistingResource
            }
            case DELETE -> {
                this.deleteResourceAasAndSubmodels(resourceEvent.getResourceId());
            }
        }
    }

    @Override
    public boolean supportsAsyncExecution() {
        return ApplicationListener.super.supportsAsyncExecution();
    }
}
