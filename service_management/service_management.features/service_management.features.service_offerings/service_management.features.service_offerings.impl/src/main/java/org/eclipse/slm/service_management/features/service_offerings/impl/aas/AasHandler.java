package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.basyx.http.Base64UrlEncodedIdentifier;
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
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionsSubmodelRepositoryHTTPApiController;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMapping;

import jakarta.annotation.PostConstruct;
import java.util.UUID;

@Component
public class AasHandler implements ApplicationListener<ServiceOfferingVersionEvent> {

    private final Logger LOG = LoggerFactory.getLogger(AasHandler.class);

    private final AasRegistryClient aasRegistryClient;

    private final AasRepositoryClient aasRepositoryClient;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final SubmodelRepositoryClient submodelRepositoryClient;

    private final ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository;

    private final String externalUrl;

    public AasHandler(AasRegistryClientFactory aasRegistryClientFactory,
                      AasRepositoryClientFactory aasRepositoryClientFactory,
                      SubmodelRegistryClientFactory submodelRegistryClientFactory,
                      SubmodelRepositoryClientFactory submodelRepositoryClientFactory,
                      ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository,
                      @Value("${deployment.url}") String externalUrl) {
        this.aasRegistryClient = AasClientSupport.aasRegistryClient(aasRegistryClientFactory);
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.submodelRepositoryClient = AasClientSupport.submodelRepositoryClient(submodelRepositoryClientFactory);
        this.serviceOfferingVersionRepository = serviceOfferingVersionRepository;
        this.externalUrl = externalUrl;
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

    private String getServiceOfferingVersionsSubmodelRepositoryUrl(Base64UrlEncodedIdentifier aasId) {
        var basePath = ServiceOfferingVersionsSubmodelRepositoryHTTPApiController.class.getAnnotation(RequestMapping.class).value()[0];
        basePath = basePath.replace("{aasId}", aasId.getEncodedIdentifier());
        var url = this.externalUrl + basePath;

        return url;
    }

    private void createServiceOfferingAasAndSubmodels(ServiceOfferingVersion serviceOfferingVersion) {
        try {
            var serviceOfferingVersionAas = new ServiceOfferingVersionAas(serviceOfferingVersion);
            var serviceOfferingVersionAasSIdEncoded = new Base64UrlEncodedIdentifier(serviceOfferingVersionAas.getId());
            this.aasRepositoryClient.upsertShell(serviceOfferingVersionAas);

            var softwareNameplateSubmodelId = SoftwareNameplateSubmodel.getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersion.getId());
            var softwareNameplateSubmodelIdEncoded = new Base64UrlEncodedIdentifier(softwareNameplateSubmodelId);
            var softwareNameplateSubmodelUrl = this.getServiceOfferingVersionsSubmodelRepositoryUrl(serviceOfferingVersionAasSIdEncoded)
                    + "/submodels/" + softwareNameplateSubmodelIdEncoded.getEncodedIdentifier();
            AasClientSupport.addSubmodelReference(this.aasRepositoryClient, serviceOfferingVersionAas.getId(), softwareNameplateSubmodelId);
            AasClientSupport.registerSubmodel(this.submodelRegistryClient,
                    softwareNameplateSubmodelUrl,
                    softwareNameplateSubmodelId,
                    SoftwareNameplateSubmodel.getSubmodelIdShortForServiceOfferingVersion(serviceOfferingVersion),
                    SoftwareNameplateSubmodel.SEMANTIC_ID_VALUE);

            var requirementsSubmodelId = RequirementsSubmodel.getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersion.getId());
            var requirementsSubmodelIdEncoded = new Base64UrlEncodedIdentifier(requirementsSubmodelId);
            var requirementsSubmodelUrl = this.getServiceOfferingVersionsSubmodelRepositoryUrl(serviceOfferingVersionAasSIdEncoded)
                    + "/submodels/" + requirementsSubmodelIdEncoded.getEncodedIdentifier();
            AasClientSupport.addSubmodelReference(this.aasRepositoryClient, serviceOfferingVersionAas.getId(), requirementsSubmodelId);
            AasClientSupport.registerSubmodel(this.submodelRegistryClient,
                    requirementsSubmodelUrl,
                    requirementsSubmodelId,
                    RequirementsSubmodel.getSubmodelIdShortForServiceOfferingVersion(serviceOfferingVersion),
                    RequirementsSubmodel.SEMANTIC_ID_VALUE);
        }
        catch (AasClientException | RetryableException e) {
            LOG.error("Unable to create AAS and submodels for ServiceOfferingVersion [id='" + serviceOfferingVersion.getId() + "']: " + e.getMessage());
        }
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

