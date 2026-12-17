package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.service_management.features.service_offerings.api.aas.ServiceOfferingVersionsSubmodelRepositoryHTTPApiConfig;
import org.eclipse.slm.service_management.features.service_offerings.impl.aas.BillOfMaterialsSubmodelProvider;
import org.eclipse.slm.service_management.features.service_offerings.impl.aas.SoftwareNameplateSubmodelProvider;
import org.eclipse.slm.service_management.features.service_offerings.impl.requirements.RequirementsSubmodelProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ServiceOfferingVersionsAasConfiguration {

    /**
     * The submodels of the service offering versions, served below
     * {@code /services/offerings/{serviceOfferingId}/versions}. API version V3.0 is what the old controllers spoke
     * and what the SLM stack's BaSyx servers support.
     */
    @Bean
    public AasEndpoint serviceOfferingVersionsEndpoint(SoftwareNameplateSubmodelProvider softwareNameplate,
                                                       RequirementsSubmodelProvider requirements,
                                                       BillOfMaterialsSubmodelProvider billOfMaterials) {
        return AasEndpoint.builder(ServiceOfferingVersionsSubmodelRepositoryHTTPApiConfig.BASE_PATH)
                .apiVersion(ApiVersion.V3_0)
                .submodels(softwareNameplate, requirements, billOfMaterials)
                .build();
    }
}
