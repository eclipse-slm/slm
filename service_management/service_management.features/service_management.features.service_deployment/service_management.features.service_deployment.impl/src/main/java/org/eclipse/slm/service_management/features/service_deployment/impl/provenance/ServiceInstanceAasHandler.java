package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import feign.RetryableException;
import jakarta.annotation.PostConstruct;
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
    private final ServiceOfferingVersionJpaRepository versions;
    private final String externalUrl;

    public ServiceInstanceAasHandler(AasRepositoryClientFactory aasRepositoryClientFactory,
                                     SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                     @Qualifier("serviceInstancesEndpoint") AasEndpoint endpoint,
                                     ServiceInstancePersistence persistence,
                                     ServiceOfferingVersionJpaRepository versions,
                                     @Value("${deployment.url}") String externalUrl) {
        this.aasRepositoryClient = AasClientSupport.aasRepositoryClient(aasRepositoryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.endpoint = endpoint;
        this.persistence = persistence;
        this.versions = versions;
        this.externalUrl = externalUrl;
    }

    /** Instances that existed before this feature get their AAS on startup. */
    @PostConstruct
    public void init() {
        try {
            for (var instance : this.persistence.getAllUnfiltered()) {
                this.ensureAas(instance.getId());
            }
        } catch (RuntimeException e) {
            LOG.warn("Creating AAS of existing service instances failed: {}", e.getMessage());
        }
    }

    /** Creates (or updates) the shell, its submodel references and registry descriptors; failures are logged only. */
    public void ensureAas(UUID serviceInstanceId) {
        try {
            var instance = this.persistence.getByIdUnfiltered(serviceInstanceId);
            if (instance.isEmpty()) {
                return;
            }
            ServiceInstance i = instance.get();
            var version = this.versions.findById(i.getServiceOfferingVersionId());
            var aas = new ServiceInstanceAas(i, ResourceAas.createAasIdFromResourceId(i.getResourceId()),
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
