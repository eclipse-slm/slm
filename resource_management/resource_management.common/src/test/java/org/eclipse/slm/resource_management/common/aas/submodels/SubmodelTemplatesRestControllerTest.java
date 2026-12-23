package org.eclipse.slm.resource_management.common.aas.submodels;

import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetAdministrationShellDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEndpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProtocolInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.core.id.IdEncoder;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

class SubmodelTemplatesRestControllerTest {

    private static SubmodelTemplatesRestController controllerWith(SubmodelTemplatesProperties properties) {
        return new SubmodelTemplatesRestController(
                mock(AasRegistryClientFactory.class, RETURNS_DEEP_STUBS),
                mock(AasRepositoryClientFactory.class, RETURNS_DEEP_STUBS),
                mock(SubmodelRegistryClientFactory.class, RETURNS_DEEP_STUBS),
                properties);
    }

    private static SubmodelTemplatesProperties bind(Map<String, String> properties) {
        return new Binder(new MapConfigurationPropertySource(properties))
                .bind("slm.aas", SubmodelTemplatesProperties.class)
                .orElseGet(SubmodelTemplatesProperties::new);
    }

    @Test
    void instancesSkipRegisteredShellsThatAreNotInTheRepository() {
        var registryFactory = mock(AasRegistryClientFactory.class, RETURNS_DEEP_STUBS);
        var repositoryFactory = mock(AasRepositoryClientFactory.class, RETURNS_DEEP_STUBS);
        var submodelRegistryFactory = mock(SubmodelRegistryClientFactory.class, RETURNS_DEEP_STUBS);
        var registry = mock(AasRegistryClient.class);
        var repository = mock(AasRepositoryClient.class);
        var submodelRegistry = mock(SubmodelRegistryClient.class);
        when(registryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(registry);
        when(repositoryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(repository);
        when(submodelRegistryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(submodelRegistry);

        var endpoint = new DefaultEndpoint.Builder()
                .protocolInformation(new DefaultProtocolInformation.Builder().href("https://example.org/x").build()).build();
        var cameraDescriptor = new DefaultAssetAdministrationShellDescriptor.Builder()
                .id("Resource_camera").idShort("camera").endpoints(List.of(endpoint)).build();
        // registered, but served by the resource management itself, not by the repository
        var resourceTypesDescriptor = new DefaultAssetAdministrationShellDescriptor.Builder()
                .id("ResourceTypes").idShort("ResourceTypes").endpoints(List.of(endpoint)).build();
        when(registry.streamAllShellDescriptors()).thenAnswer(i -> Stream.of(resourceTypesDescriptor, cameraDescriptor));
        when(repository.findShell("ResourceTypes")).thenReturn(Optional.empty());
        when(repository.findShell("Resource_camera")).thenReturn(Optional.of(new DefaultAssetAdministrationShell.Builder()
                .id("Resource_camera")
                .submodels(List.of(new DefaultReference.Builder().keys(List.of(new DefaultKey.Builder()
                        .type(KeyTypes.SUBMODEL).value("camera-sm").build())).build()))
                .build()));
        when(submodelRegistry.streamAllSubmodelDescriptors()).thenAnswer(i -> Stream.of(new DefaultSubmodelDescriptor.Builder()
                .id("camera-sm").endpoints(List.of(endpoint))
                .semanticId(new DefaultReference.Builder().keys(List.of(new DefaultKey.Builder()
                        .type(KeyTypes.GLOBAL_REFERENCE).value("https://example.org/templates/camera").build())).build())
                .build()));

        var controller = new SubmodelTemplatesRestController(registryFactory, repositoryFactory, submodelRegistryFactory,
                bind(Map.of()));
        var response = controller.getSubmodelTemplateInstancesBySemanticId(
                IdEncoder.encode("https://example.org/templates/camera"), null);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        var instances = (List<Map<String, String>>) response.getBody();
        assertEquals(1, instances.size());
        assertEquals("Resource_camera", instances.get(0).get("id"));
    }

    @Test
    void returnsEmptyListWhenNothingIsConfigured() {
        var response = controllerWith(bind(Map.of())).getSubmodelTemplates();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody().isEmpty());
    }

    @Test
    void returnsConfiguredSubmodelTemplates() {
        var properties = bind(Map.of(
                "slm.aas.submodel-templates[0].name", "Camera",
                "slm.aas.submodel-templates[0].semantic-id", "https://example.org/templates/camera",
                "slm.aas.submodel-templates[1].name", "Robot",
                "slm.aas.submodel-templates[1].semantic-id", "https://example.org/templates/robot"));

        var response = controllerWith(properties).getSubmodelTemplates();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(2, response.getBody().size());
        assertEquals(new SubmodelTemplateDTO("Camera", "https://example.org/templates/camera"), response.getBody().get(0));
        assertEquals(new SubmodelTemplateDTO("Robot", "https://example.org/templates/robot"), response.getBody().get(1));
    }
}
