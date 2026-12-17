package org.eclipse.slm.service_management.features.service_offerings.impl;

import org.eclipse.slm.common.utils.objectmapper.ObjectMapperUtils;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.codesys.CodesysDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.compose.DockerComposeDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendorDeveloper;
import org.keycloak.representations.idm.UserRepresentation;
import org.modelmapper.AbstractConverter;
import org.modelmapper.Converter;
import org.modelmapper.PropertyMap;

import java.util.UUID;

public class DTOConfig {

    private static boolean configured = false;

    /**
     * Configures the shared {@link ObjectMapperUtils#modelMapper}. Idempotent: adding the mappings twice fails, and
     * the application as well as several tests in one JVM call it.
     */
    public static synchronized void configureModelMapper() {
        if (configured) {
            return;
        }
        configured = true;

        // Mapping a deployment definition to the abstract DeploymentDefinition keeps its concrete type (in both
        // directions, entity and DTO use the same classes)
        ObjectMapperUtils.modelMapper.typeMap(DockerContainerDeploymentDefinition.class, DeploymentDefinition.class)
                .setProvider(provisionRequest -> ObjectMapperUtils.map(provisionRequest.getSource(), DockerContainerDeploymentDefinition.class));
        ObjectMapperUtils.modelMapper.typeMap(DockerComposeDeploymentDefinition.class, DeploymentDefinition.class)
                .setProvider(provisionRequest -> ObjectMapperUtils.map(provisionRequest.getSource(), DockerComposeDeploymentDefinition.class));
        ObjectMapperUtils.modelMapper.typeMap(KubernetesDeploymentDefinition.class, DeploymentDefinition.class)
                .setProvider(provisionRequest -> ObjectMapperUtils.map(provisionRequest.getSource(), KubernetesDeploymentDefinition.class));
        ObjectMapperUtils.modelMapper.typeMap(FileArchiveDeploymentDefinition.class, DeploymentDefinition.class)
                .setProvider(provisionRequest -> ObjectMapperUtils.map(provisionRequest.getSource(), FileArchiveDeploymentDefinition.class));
        ObjectMapperUtils.modelMapper.typeMap(CodesysDeploymentDefinition.class, DeploymentDefinition.class)
                .setProvider(provisionRequest -> ObjectMapperUtils.map(provisionRequest.getSource(), CodesysDeploymentDefinition.class));
        // Keycloak UserRepresentation --> ServiceVendorDeveloperDTO
        Converter<UserRepresentation, UUID> uuidConverter = new AbstractConverter<UserRepresentation, UUID>() {
            protected UUID convert(UserRepresentation source) {
                return UUID.fromString(source.getId());
            }
        };
        ObjectMapperUtils.modelMapper.addMappings(new PropertyMap<UserRepresentation, ServiceVendorDeveloper>() {
            protected void configure() {
                try {
                    using(uuidConverter).map(source).setId(null);
                } catch (Exception ex) {
                    System.out.println("Error.");
                }
            }
        });
    }

}

