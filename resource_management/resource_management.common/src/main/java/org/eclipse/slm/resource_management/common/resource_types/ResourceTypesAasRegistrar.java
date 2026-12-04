package org.eclipse.slm.resource_management.common.resource_types;

import feign.RetryableException;
import jakarta.annotation.PostConstruct;
import org.eclipse.digitaltwin.basyx.core.pagination.PaginationInfo;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClient;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.core.error.AasClientException;
import org.eclipse.slm.resource_management.common.aas.AasClientSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.eclipse.slm.aas.repositories.PathInspector;
import org.eclipse.slm.resource_management.common.resource_types.aas.shells.ResourceTypesAasFactory;
import org.eclipse.slm.resource_management.common.resource_types.aas.shells.ResourceTypesAasServiceHTTPApiController;
import org.eclipse.slm.resource_management.common.resource_types.aas.submodels.ResourceTypeSubmodelRepositoryFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Base64;

@Component
public class ResourceTypesAasRegistrar {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceTypesAasRegistrar.class);

    private final AasRegistryClient aasRegistryClient;

    private final SubmodelRegistryClient submodelRegistryClient;

    private final ResourceTypesAasFactory resourceTypesAasFactory;

    private final ResourceTypeSubmodelRepositoryFactory resourceTypeSubmodelRepositoryFactory;

    private final String deploymentScheme;

    private final String deploymentUrl;

    public ResourceTypesAasRegistrar(AasRegistryClientFactory aasRegistryClientFactory,
                                     SubmodelRegistryClientFactory submodelRegistryClientFactory,
                                     ResourceTypesAasFactory resourceTypesAasFactory,
                                     ResourceTypeSubmodelRepositoryFactory resourceTypeSubmodelRepositoryFactory,
                                     @Value("${deployment.scheme}") String deploymentScheme,
                                     @Value("${deployment.url}") String deploymentUrl
    ) {
        this.aasRegistryClient = AasClientSupport.aasRegistryClient(aasRegistryClientFactory);
        this.submodelRegistryClient = AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory);
        this.resourceTypesAasFactory = resourceTypesAasFactory;
        this.resourceTypeSubmodelRepositoryFactory = resourceTypeSubmodelRepositoryFactory;
        this.deploymentScheme = deploymentScheme;
        this.deploymentUrl = deploymentUrl;
    }

    @PostConstruct
    public void registerShellsAndSubmodels() {

        // Register Resource Types AAS
        var resourceTypesAas = resourceTypesAasFactory.createAas("");
        var resourceTypesAasControllerPathForAas = PathInspector.getRequestPathForMethod(
                ResourceTypesAasServiceHTTPApiController.class, "getAssetAdministrationShell");
        var resourceTypeAasEndpointUrl = this.deploymentUrl + resourceTypesAasControllerPathForAas;
        var resourceTypeAasDescriptor = AasClientSupport.shellDescriptor(
                resourceTypesAas,
                this.deploymentScheme,
                resourceTypeAasEndpointUrl);
        try {
            this.aasRegistryClient.upsertShellDescriptor(resourceTypeAasDescriptor);
        } catch (AasClientException | RetryableException e) {
            // The registration must not prevent the start of the service (the old client only logged errors)
            LOG.error("Unable to register resource types AAS in AAS registry: {}", e.getMessage(), e);
        }

        // Register Resource Type Submodels
        var resourceTypeSubmodels = resourceTypeSubmodelRepositoryFactory.getSubmodelRepository("")
                .getAllSubmodels(new PaginationInfo(Integer.MAX_VALUE, null));

        for (var submodel : resourceTypeSubmodels.getResult()) {
            var submodelIdBase64Encoded = Base64.getEncoder().encodeToString(submodel.getId().getBytes());
            var resourceTypesAasControllerPathForSubmodel = PathInspector.getRequestPathForMethod(
                    ResourceTypesAasServiceHTTPApiController.class, "getSubmodelById");
            resourceTypesAasControllerPathForSubmodel = resourceTypesAasControllerPathForSubmodel
                    .replace("{submodelIdentifier}", submodelIdBase64Encoded);
            var resourceTypeSubmodelEndpointUrl = this.deploymentUrl + resourceTypesAasControllerPathForSubmodel;
            var submodelDescriptor = AasClientSupport.submodelDescriptor(
                    submodel,
                    this.deploymentScheme,
                    resourceTypeSubmodelEndpointUrl
            );

            try {
                this.submodelRegistryClient.upsertSubmodelDescriptor(submodelDescriptor);
            } catch (AasClientException | RetryableException e) {
                LOG.error("Unable to register resource type submodel [id='{}'] in submodel registry: {}", submodel.getId(), e.getMessage(), e);
            }
        }

    }

}
