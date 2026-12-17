package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.service_management.features.service_deployment.api.aas.ServiceInstancesSubmodelRepositoryHTTPApiConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ServiceInstancesAasConfiguration {

    /** Submodels of the service instances (software nameplate, change log), served below {@code /services/instances/{id}/aas}. */
    @Bean
    public AasEndpoint serviceInstancesEndpoint(InstanceSoftwareNameplateSubmodelProvider nameplate,
                                                ChangeLogSubmodelProvider changeLog) {
        return AasEndpoint.builder(ServiceInstancesSubmodelRepositoryHTTPApiConfig.BASE_PATH)
                .apiVersion(ApiVersion.V3_0)
                .submodels(nameplate, changeLog)
                .build();
    }
}
