package org.eclipse.slm.service_management.features.service_offerings.impl.aas;

import feign.RetryableException;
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
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionBillOfMaterialsJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

/**
 * Adds the BillOfMaterials submodel to the shell of a service offering version (submodel reference and submodel
 * descriptor) when the version has a bill of materials, and removes it when it has none any more.
 *
 * <p>Separate from {@link AasHandler}, which creates the shells and the standard submodels:
 * <ul>
 *     <li>new shells (new versions, and all shells at start): {@link AasHandler} calls
 *     {@link #onShellCreated(ServiceOfferingVersion)} after it created the shell, so the shell exists</li>
 *     <li>changed versions and bills of materials ({@link ServiceOfferingVersionEvent.Operation#UPDATE}): adds or
 *     removes the submodel</li>
 *     <li>deleted versions ({@link ServiceOfferingVersionEvent.Operation#DELETE}): removes the submodel descriptor
 *     (the shell with its references is deleted by {@link AasHandler}, which also removes the descriptors of the
 *     submodels it still references)</li>
 * </ul>
 */
@Component
public class BillOfMaterialsAasRegistrar
        implements ApplicationListener<ServiceOfferingVersionEvent>, ServiceOfferingVersionShellListener {

    private static final Logger LOG = LoggerFactory.getLogger(BillOfMaterialsAasRegistrar.class);

    private final AasRepositoryClient aasRepositoryClient;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository;

    private final ServiceOfferingVersionBillOfMaterialsJpaRepository billOfMaterialsRepository;

    private final AasEndpoint serviceOfferingVersionsEndpoint;

    private final String externalUrl;

    public BillOfMaterialsAasRegistrar(AasRepositoryClientFactory aasRepositoryClientFactory,
                                       SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                       ServiceOfferingVersionJpaRepository serviceOfferingVersionRepository,
                                       ServiceOfferingVersionBillOfMaterialsJpaRepository billOfMaterialsRepository,
                                       @Qualifier("serviceOfferingVersionsEndpoint") AasEndpoint serviceOfferingVersionsEndpoint,
                                       @Value("${deployment.url}") String externalUrl) {
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.serviceOfferingVersionRepository = serviceOfferingVersionRepository;
        this.billOfMaterialsRepository = billOfMaterialsRepository;
        this.serviceOfferingVersionsEndpoint = serviceOfferingVersionsEndpoint;
        this.externalUrl = externalUrl;
    }

    @Override
    public void onShellCreated(ServiceOfferingVersion serviceOfferingVersion) {
        // Nothing to remove from a new shell
        if (this.billOfMaterialsRepository.existsById(serviceOfferingVersion.getId())) {
            this.update(serviceOfferingVersion);
        }
    }

    @Override
    public void onApplicationEvent(ServiceOfferingVersionEvent event) {
        switch (event.getOperation()) {
            case UPDATE -> this.serviceOfferingVersionRepository
                    .findById(event.getServiceOfferingVersionId())
                    .ifPresent(this::update);
            case DELETE -> this.unregister(event.getServiceOfferingVersionId());
            // CREATE: onShellCreated, called by the AasHandler once the shell exists
            default -> { }
        }
    }

    void update(ServiceOfferingVersion serviceOfferingVersion) {
        if (!this.billOfMaterialsRepository.existsById(serviceOfferingVersion.getId())) {
            this.removeReference(serviceOfferingVersion.getId());
            this.unregister(serviceOfferingVersion.getId());
            return;
        }
        var aasId = ServiceOfferingVersionAas.createAasIdFromServiceOfferingVersionId(serviceOfferingVersion.getId());
        var submodelId = BillOfMaterialsSubmodel.getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersion.getId());
        try {
            AasClientSupport.addSubmodelReference(this.aasRepositoryClient, aasId, submodelId);
            var submodelUrl = this.serviceOfferingVersionsEndpoint.submodelUrl(
                    URI.create(this.externalUrl),
                    Map.of("serviceOfferingId", serviceOfferingVersion.getServiceOffering().getId().toString()),
                    submodelId);
            AasClientSupport.registerSubmodel(this.submodelRegistryClient, submodelUrl, submodelId,
                    BillOfMaterialsSubmodel.SUBMODEL_ID_PREFIX, BillOfMaterialsSubmodel.SEMANTIC_ID_VALUE);
        } catch (AasClientException | RetryableException e) {
            LOG.error("Unable to add BillOfMaterials submodel to ServiceOfferingVersion [id='{}']: {}",
                    serviceOfferingVersion.getId(), e.getMessage());
        }
    }

    /** Removes the submodel reference from the shell of the version, if there is one */
    private void removeReference(UUID serviceOfferingVersionId) {
        var aasId = ServiceOfferingVersionAas.createAasIdFromServiceOfferingVersionId(serviceOfferingVersionId);
        var submodelId = BillOfMaterialsSubmodel.getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersionId);
        try {
            this.aasRepositoryClient.shell(aasId).deleteSubmodelReference(submodelId);
        } catch (NotFoundException notReferenced) {
            LOG.debug("Submodel [id='{}'] not referenced by shell [id='{}']", submodelId, aasId);
        } catch (AasClientException | RetryableException e) {
            LOG.error("Unable to remove BillOfMaterials submodel reference of ServiceOfferingVersion [id='{}']: {}",
                    serviceOfferingVersionId, e.getMessage());
        }
    }

    /** Removes the submodel descriptor of the version, if there is one */
    private void unregister(UUID serviceOfferingVersionId) {
        var submodelId = BillOfMaterialsSubmodel.getSubmodelIdForServiceOfferingVersionId(serviceOfferingVersionId);
        try {
            this.submodelRegistryClient.deleteSubmodelDescriptor(submodelId);
        } catch (NotFoundException notRegistered) {
            LOG.debug("Submodel descriptor [id='{}'] not registered", submodelId);
        } catch (AasClientException | RetryableException e) {
            LOG.error("Unable to remove BillOfMaterials submodel descriptor of ServiceOfferingVersion [id='{}']: {}",
                    serviceOfferingVersionId, e.getMessage());
        }
    }
}
