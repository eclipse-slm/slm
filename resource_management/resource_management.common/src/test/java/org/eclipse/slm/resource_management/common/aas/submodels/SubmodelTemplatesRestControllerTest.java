package org.eclipse.slm.resource_management.common.aas.submodels;

import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.http.HttpStatus;

import java.util.Map;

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
