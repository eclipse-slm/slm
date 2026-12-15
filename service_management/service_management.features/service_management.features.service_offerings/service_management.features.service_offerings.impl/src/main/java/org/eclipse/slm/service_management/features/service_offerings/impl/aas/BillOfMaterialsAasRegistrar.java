package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import feign.RetryableException;
import jakarta.annotation.PostConstruct;
import org.eclipse.slm.aas.clients.core.error.AasClientException;
import org.eclipse.slm.aas.clients.core.error.NotFoundException;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionEvent;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionAas;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Map;

/**
 * Adds the BillOfMaterials submodel to the shell of a service offering version (submodel reference and submodel
 * descriptor) when the version has a bill of materials, and removes it when it has none any more.
 *
 * <p>Separate from {@link AasHandler}, which creates the shell and the other submodels. It depends on the
 * {@link AasHandler} bean, so the handler creates the shells first (at start, and as the earlier registered listener
 * for a new version). Removing the shell of a deleted version removes this submodel as well ({@link AasHandler}
 * deletes all submodels referenced by the shell).
 */
@Component
public class BillOfMaterialsAasRegistrar implements ApplicationListener<ServiceOfferingVersionEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(BillOfMaterialsAasRegistrar.class);

    private final AasRepositoryClient aasRepositoryClient;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository;

    private final AasEndpoint serviceOfferingVersionsEndpoint;

    private final String externalUrl;

    public BillOfMaterialsAasRegistrar(AasRepositoryClientFactory aasRepositoryClientFactory,
                                       SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                       ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository,
                                       @Qualifier("serviceOfferingVersionsEndpoint") AasEndpoint serviceOfferingVersionsEndpoint,
                                       @Value("${deployment.url}") String externalUrl,
                                       // Not used, only makes sure the AasHandler creates the shells before
                                       @SuppressWarnings("unused") AasHandler aasHandler) {
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.serviceOfferingVersionRepository = serviceOfferingVersionRepository;
        this.serviceOfferingVersionsEndpoint = serviceOfferingVersionsEndpoint;
        this.externalUrl = externalUrl;
    }

    @PostConstruct
    public void init() {
        try {
            for (var serviceOfferingVersion : this.serviceOfferingVersionRepository.findAll()) {
                if (BillOfMaterialsSubmodelProvider.hasBillOfMaterials(serviceOfferingVersion)) {
                    this.update(serviceOfferingVersion);
                }
            }
        } catch (RuntimeException e) {
            LOG.error(e.getMessage());
        }
    }

    @Override
    public void onApplicationEvent(ServiceOfferingVersionEvent event) {
        switch (event.getOperation()) {
            case CREATE, UPDATE -> this.serviceOfferingVersionRepository
                    .findById(event.getServiceOfferingVersionId())
                    .ifPresent(this::update);
            default -> { }
        }
    }

    void update(ServiceOfferingVersion serviceOfferingVersion) {
        var aasId = ServiceOfferingVersionAas.createAasIdFromServiceOfferingVersionId(serviceOfferingVersion.getId());
        var submodelId = BillOfMaterialsSubmodel.getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersion.getId());
        try {
            if (BillOfMaterialsSubmodelProvider.hasBillOfMaterials(serviceOfferingVersion)) {
                AasClientSupport.addSubmodelReference(this.aasRepositoryClient, aasId, submodelId);
                var submodelUrl = this.serviceOfferingVersionsEndpoint.submodelUrl(
                        URI.create(this.externalUrl),
                        Map.of("serviceOfferingId", serviceOfferingVersion.getServiceOffering().getId().toString()),
                        submodelId);
                AasClientSupport.registerSubmodel(this.submodelRegistryClient, submodelUrl, submodelId,
                        BillOfMaterialsSubmodel.SUBMODEL_ID_PREFIX, BillOfMaterialsSubmodel.SEMANTIC_ID_VALUE);
            } else {
                try {
                    this.aasRepositoryClient.shell(aasId).deleteSubmodelReference(submodelId);
                } catch (NotFoundException notReferenced) {
                    LOG.debug("Submodel [id='{}'] not referenced by shell [id='{}']", submodelId, aasId);
                }
                try {
                    this.submodelRegistryClient.deleteSubmodelDescriptor(submodelId);
                } catch (NotFoundException notRegistered) {
                    LOG.debug("Submodel descriptor [id='{}'] not registered", submodelId);
                }
            }
        } catch (AasClientException | RetryableException e) {
            LOG.error("Unable to update BillOfMaterials submodel of ServiceOfferingVersion [id='{}']: {}",
                    serviceOfferingVersion.getId(), e.getMessage());
        }
    }
}
