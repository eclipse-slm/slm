package org.eclipse.slm.service_management.features.service_offerings.importer;

import org.eclipse.slm.common.utils.objectmapper.ObjectMapperUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinitionDTOFileImport;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinitionDTOFileImport;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinitionDTOFileImport;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerRestartPolicy;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinitionDTOFileImport;
import org.modelmapper.Converter;
import org.modelmapper.spi.MappingContext;

import java.util.Locale;

public class DTOConfig {

    public static void configureModelMapper() {

        var dockerRestartPolicyConverter = new Converter<String, DockerRestartPolicy>()
        {
            public DockerRestartPolicy convert(MappingContext<String, DockerRestartPolicy> context)
            {
                String sourceString = context.getSource().toUpperCase(Locale.ROOT).replace("-", "_");
                var restartPolicy = DockerRestartPolicy.valueOf(sourceString);
                return restartPolicy;
            }
        };

        var deploymentDefinitionConverter = new Converter<DeploymentDefinitionDTOFileImport, DeploymentDefinition>()
        {
            public DeploymentDefinition convert(MappingContext<DeploymentDefinitionDTOFileImport, DeploymentDefinition> context)
            {
                var deploymentDefinition = ObjectMapperUtils.modelMapper
                        .map(context.getSource(), DeploymentDefinition.class);
                return deploymentDefinition;
            }
        };

        // DTO --> Entity
        ObjectMapperUtils.modelMapper.addConverter(dockerRestartPolicyConverter);
        ObjectMapperUtils.modelMapper.addConverter(deploymentDefinitionConverter);
        ObjectMapperUtils.modelMapper.typeMap(DockerContainerDeploymentDefinitionDTOFileImport.class, DeploymentDefinition.class)
                .setProvider(provisionRequest -> ObjectMapperUtils.map(provisionRequest.getSource(), DockerContainerDeploymentDefinition.class));
        ObjectMapperUtils.modelMapper.typeMap(DockerComposeDeploymentDefinitionDTOFileImport.class, DeploymentDefinition.class)
                .setProvider(provisionRequest -> ObjectMapperUtils.map(provisionRequest.getSource(), DockerComposeDeploymentDefinition.class));
        ObjectMapperUtils.modelMapper.typeMap(KubernetesDeploymentDefinitionDTOFileImport.class, DeploymentDefinition.class)
                .setProvider(provisionRequest -> ObjectMapperUtils.map(provisionRequest.getSource(), KubernetesDeploymentDefinition.class));
    }

}
