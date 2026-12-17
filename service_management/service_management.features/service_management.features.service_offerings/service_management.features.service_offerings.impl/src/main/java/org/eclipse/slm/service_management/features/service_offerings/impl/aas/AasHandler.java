package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import feign.RetryableException;
import org.eclipse.slm.aas.clients.core.error.AasClientException;
import org.eclipse.slm.aas.clients.core.error.NotFoundException;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClient;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClientFactory;
import org.eclipse.slm.service_management.features.service_offerings.impl.requirements.RequirementsSubmodel;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionAas;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Qualifier;

import jakarta.annotation.PostConstruct;
import java.net.URI;
import java.util.Map;
import java.util.UUID;

@Component
public class AasHandler implements ApplicationListener<ServiceOfferingVersionEvent> {

    private final Logger LOG = LoggerFactory.getLogger(AasHandler.class);

    private final AasRegistryClient aasRegistryClient;

    private final AasRepositoryClient aasRepositoryClient;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final SubmodelRepositoryClient submodelRepositoryClient;

    private final ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository;

    private final AasEndpoint serviceOfferingVersionsEndpoint;

    private final String externalUrl;

    private final ObjectProvider<ServiceOfferingVersionShellListener> shellListeners;

    public AasHandler(AasRegistryClientFactory aasRegistryClientFactory,
                      AasRepositoryClientFactory aasRepositoryClientFactory,
                      SubmodelRegistryClientFactory submodelRegistryClientFactory,
                      SubmodelRepositoryClientFactory submodelRepositoryClientFactory,
                      ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository,
                      @Qualifier("serviceOfferingVersionsEndpoint") AasEndpoint serviceOfferingVersionsEndpoint,
                      @Value("${deployment.url}") String externalUrl,
                      ObjectProvider<ServiceOfferingVersionShellListener> shellListeners) {
        this.aasRegistryClient = AasClientSupport.aasRegistryClient(aasRegistryClientFactory);
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.submodelRepositoryClient = AasClientSupport.submodelRepositoryClient(submodelRepositoryClientFactory);
        this.serviceOfferingVersionRepository = serviceOfferingVersionRepository;
        this.serviceOfferingVersionsEndpoint = serviceOfferingVersionsEndpoint;
        this.externalUrl = externalUrl;
        this.shellListeners = shellListeners;
    }

    @PostConstruct
    public void init() {
        // Create AAS for all service offering versions
        try {
            var serviceOfferingVersions = this.serviceOfferingVersionRepository.findAll();

            for (var serviceOfferingVersion : serviceOfferingVersions) {
                this.createServiceOfferingAasAndSubmodels(serviceOfferingVersion);
            }
        } catch (RuntimeException e) {
            LOG.error(e.getMessage());
        }
    }

    private String getSubmodelUrl(ServiceOfferingVersion serviceOfferingVersion, String submodelId) {
        return this.serviceOfferingVersionsEndpoint.submodelUrl(
                URI.create(this.externalUrl),
                Map.of("serviceOfferingId", serviceOfferingVersion.getServiceOffering().getId().toString()),
                submodelId);
    }

    private void createServiceOfferingAasAndSubmodels(ServiceOfferingVersion serviceOfferingVersion) {
        try {
            var serviceOfferingVersionAas = new ServiceOfferingVersionAas(serviceOfferingVersion);
            this.aasRepositoryClient.upsertShell(serviceOfferingVersionAas);

            var softwareNameplateSubmodelId = SoftwareNameplateSubmodel.getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersion.getId());
            var softwareNameplateSubmodelUrl = this.getSubmodelUrl(serviceOfferingVersion, softwareNameplateSubmodelId);
            AasClientSupport.addSubmodelReference(this.aasRepositoryClient, serviceOfferingVersionAas.getId(), softwareNameplateSubmodelId);
            AasClientSupport.registerSubmodel(this.submodelRegistryClient,
                    softwareNameplateSubmodelUrl,
                    softwareNameplateSubmodelId,
                    SoftwareNameplateSubmodel.getSubmodelIdShortForServiceOfferingVersion(serviceOfferingVersion),
                    SoftwareNameplateSubmodel.SEMANTIC_ID_VALUE);

            var requirementsSubmodelId = RequirementsSubmodel.getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersion.getId());
            var requirementsSubmodelUrl = this.getSubmodelUrl(serviceOfferingVersion, requirementsSubmodelId);
            AasClientSupport.addSubmodelReference(this.aasRepositoryClient, serviceOfferingVersionAas.getId(), requirementsSubmodelId);
            AasClientSupport.registerSubmodel(this.submodelRegistryClient,
                    requirementsSubmodelUrl,
                    requirementsSubmodelId,
                    RequirementsSubmodel.getSubmodelIdShortForServiceOfferingVersion(serviceOfferingVersion),
                    RequirementsSubmodel.SEMANTIC_ID_VALUE);
        }
        catch (AasClientException | RetryableException e) {
            LOG.error("Unable to create AAS and submodels for ServiceOfferingVersion [id='" + serviceOfferingVersion.getId() + "']: " + e.getMessage());
            return;
        }
        this.notifyShellCreated(serviceOfferingVersion);
    }

    /** Lets the {@link ServiceOfferingVersionShellListener}s add their submodels to the shell */
    private void notifyShellCreated(ServiceOfferingVersion serviceOfferingVersion) {
        this.shellListeners.orderedStream().forEach(listener -> {
            try {
                listener.onShellCreated(serviceOfferingVersion);
            } catch (RuntimeException e) {
                LOG.error("Shell listener " + listener.getClass().getSimpleName() + " failed for ServiceOfferingVersion [id='"
                        + serviceOfferingVersion.getId() + "']: " + e.getMessage());
            }
        });
    }

    private void deleteServiceOfferingVersionAasAndSubmodels(UUID serviceOfferingVersion) {
        try {
            var serviceOfferingVersionAasId = ServiceOfferingVersionAas.createAasIdFromServiceOfferingVersionId(serviceOfferingVersion);
            var serviceOfferingVersionAas = this.aasRepositoryClient.getShell(serviceOfferingVersionAasId);

            for (var submodelRef : serviceOfferingVersionAas.getSubmodels()) {
                if (submodelRef.getKeys().get(0).getType().equals(KeyTypes.SUBMODEL)) {
                    var submodelId = submodelRef.getKeys().get(0).getValue();

                    var submodelDescriptorOptional = this.submodelRegistryClient.findSubmodelDescriptor(submodelId);
                    if (submodelDescriptorOptional.isPresent()) {
                        var endpoint = submodelDescriptorOptional.get().getEndpoints().get(0).getProtocolInformation().getHref();

                        if (endpoint.startsWith(this.submodelRepositoryClient.baseUrl())) {
                            try {
                                this.submodelRepositoryClient.deleteSubmodel(submodelId);
                            } catch (NotFoundException alreadyDeleted) {
                                LOG.debug("Submodel [id='{}'] already deleted", submodelId);
                            }
                        }
                    }
                    try {
                        this.submodelRegistryClient.deleteSubmodelDescriptor(submodelId);
                    } catch (NotFoundException alreadyUnregistered) {
                        LOG.debug("Submodel descriptor [id='{}'] already deleted", submodelId);
                    }
                }
            }
            this.aasRepositoryClient.deleteShell(serviceOfferingVersionAasId);

        } catch (AasClientException | RetryableException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void onApplicationEvent(ServiceOfferingVersionEvent serviceOfferingVersionEvent) {
        switch (serviceOfferingVersionEvent.getOperation()) {
            case CREATE -> {
                var optionalServiceOfferingVersion = this.serviceOfferingVersionRepository
                        .findById(serviceOfferingVersionEvent.getServiceOfferingVersionId());
                optionalServiceOfferingVersion.ifPresent(this::createServiceOfferingAasAndSubmodels);
            }
            case DELETE -> {
                this.deleteServiceOfferingVersionAasAndSubmodels(serviceOfferingVersionEvent.getServiceOfferingVersionId());
            }
        }
    }

    @Override
    public boolean supportsAsyncExecution() {
        return ApplicationListener.super.supportsAsyncExecution();
    }
}

