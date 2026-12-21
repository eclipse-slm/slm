package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import feign.RetryableException;
import org.eclipse.slm.aas.clients.core.error.AasClientException;
import org.eclipse.slm.aas.clients.core.error.NotFoundException;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.resource_management.common.aas.ResourceAas;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.impl.aas.AasClientSupport;
import org.eclipse.slm.service_management.features.service_offerings.impl.aas.SoftwareNameplateSubmodel;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Lifecycle of the AAS of a service instance. The shell is created when an instance is deployed and kept (with its
 * change log) when it is undeployed; it is deleted only by the retention job. The submodels are generated on
 * request by the providers of the {@code serviceInstancesEndpoint}, so nothing is written to them here.
 */
@Component
public class ServiceInstanceAasHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceInstanceAasHandler.class);

    private final AasRepositoryClient aasRepositoryClient;
    private final SubmodelRegistryClient submodelRegistryClient;
    private final AasEndpoint endpoint;
    private final ServiceInstancePersistence persistence;
    private final InstanceProvenanceService provenance;
    private final ServiceOfferingVersionJpaRepository versions;
    private final String externalUrl;

    public ServiceInstanceAasHandler(AasRepositoryClientFactory aasRepositoryClientFactory,
                                     SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                     @Qualifier("serviceInstancesEndpoint") AasEndpoint endpoint,
                                     ServiceInstancePersistence persistence,
                                     InstanceProvenanceService provenance,
                                     ServiceOfferingVersionJpaRepository versions,
                                     @Value("${deployment.url}") String externalUrl) {
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.endpoint = endpoint;
        this.persistence = persistence;
        this.provenance = provenance;
        this.versions = versions;
        this.externalUrl = externalUrl;
    }

    /** Instances that existed before this feature get their AAS on startup. */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void init() {
        // after startup and off the startup thread: one failing AAS server must not delay or break the start
        java.util.concurrent.CompletableFuture.runAsync(this::backfill);
    }

    private void backfill() {
        List<ServiceInstance> instances;
        try {
            instances = this.persistence.getAllUnfiltered();
        } catch (RuntimeException e) {
            LOG.warn("Creating AAS of existing service instances failed: {}", e.getMessage());
            return;
        }
        // one broken instance must not keep the others from getting their provenance and AAS
        for (var instance : instances) {
            try {
                if (this.provenance.find(instance.getId()).isEmpty()) {
                    this.provenance.record(instance.getId(), instance.getResourceId(), instance.getServiceOfferingVersionId(),
                            InstanceProvenanceService.DEPLOYED, this.persistence.getOwnerGroups(instance.getId()));
                }
                this.ensureAas(instance.getId());
            } catch (RuntimeException e) {
                LOG.warn("Creating provenance and AAS of service instance [id='{}'] failed: {}", instance.getId(), e.getMessage());
            }
        }
    }

    /** Creates (or updates) the shell, its submodel references and registry descriptors; failures are logged only. */
    public void ensureAas(UUID serviceInstanceId) {
        try {
            var row = this.provenance.find(serviceInstanceId);
            if (row.isEmpty() || row.get().getResourceId() == null || row.get().getServiceOfferingVersionId() == null) {
                return;
            }
            var version = this.versions.findById(row.get().getServiceOfferingVersionId());
            var aas = new ServiceInstanceAas(serviceInstanceId, row.get().getResourceId(),
                    row.get().getServiceOfferingVersionId(),
                    ResourceAas.createAasIdFromResourceId(row.get().getResourceId()),
                    version.map(v -> v.getServiceOffering().getName()).orElse("unknown"),
                    version.map(v -> v.getVersion()).orElse("unknown"));
            this.aasRepositoryClient.upsertShell(aas);

            var nameplateId = InstanceSoftwareNameplateSubmodelProvider.PREFIX + serviceInstanceId;
            var changeLogId = ChangeLogSubmodel.SUBMODEL_ID_PREFIX + serviceInstanceId;
            for (var entry : Map.of(nameplateId, SoftwareNameplateSubmodel.SEMANTIC_ID_VALUE,
                    changeLogId, ChangeLogSubmodel.SEMANTIC_ID_VALUE).entrySet()) {
                AasClientSupport.addSubmodelReference(this.aasRepositoryClient, aas.getId(), entry.getKey());
                AasClientSupport.registerSubmodel(this.submodelRegistryClient, this.submodelUrl(serviceInstanceId, entry.getKey()),
                        entry.getKey(), entry.getKey().replace("-", "_"), entry.getValue());
            }
        } catch (AasClientException | RetryableException e) {
            LOG.error("Unable to create AAS of service instance [id='{}']: {}", serviceInstanceId, e.getMessage());
        }
    }

    /** Removes shell and registry descriptors (retention of undeployed instances). The log is deleted separately. */
    public void deleteAas(UUID serviceInstanceId) {
        try {
            for (var id : new String[]{InstanceSoftwareNameplateSubmodelProvider.PREFIX + serviceInstanceId,
                    ChangeLogSubmodel.SUBMODEL_ID_PREFIX + serviceInstanceId}) {
                try {
                    this.submodelRegistryClient.deleteSubmodelDescriptor(id);
                } catch (NotFoundException alreadyGone) {
                    LOG.debug("Submodel descriptor [id='{}'] already deleted", id);
                }
            }
            try {
                this.aasRepositoryClient.deleteShell(ServiceInstanceAas.createAasIdFromServiceInstanceId(serviceInstanceId));
            } catch (NotFoundException alreadyGone) {
                LOG.debug("AAS of service instance [id='{}'] already deleted", serviceInstanceId);
            }
        } catch (AasClientException | RetryableException e) {
            throw new RuntimeException(e);
        }
    }

    private String submodelUrl(UUID serviceInstanceId, String submodelId) {
        return this.endpoint.submodelUrl(URI.create(this.externalUrl),
                Map.of("serviceInstanceId", serviceInstanceId.toString()), submodelId);
    }
}
