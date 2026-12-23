package org.eclipse.slm.resource_management.features.importer;

import org.eclipse.digitaltwin.aas4j.v3.dataformat.core.DeserializationException;
import org.eclipse.slm.platform_management.service.client.PlatformManagementClientFactory;
import org.eclipse.slm.resource_management.common.aas.ResourcesSubmodelManager;
import org.eclipse.slm.resource_management.common.location.LocationHandler;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityJobService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/** Import errors reach the client with a message that says what went wrong, and with the right status. */
class ImporterServiceErrorTest {

    private ResourcesSubmodelManager resourcesSubmodelManager;

    private ImporterService importerService;

    private JwtAuthenticationToken jwtAuthenticationToken;

    @BeforeEach
    void setUp() {
        this.resourcesSubmodelManager = mock(ResourcesSubmodelManager.class);
        this.importerService = new ImporterService(mock(ResourcesManager.class), mock(CapabilityJobService.class),
                mock(LocationHandler.class), this.resourcesSubmodelManager, mock(RemoteAccessManager.class),
                mock(PlatformManagementClientFactory.class));
        var jwt = Jwt.withTokenValue("token").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("groups", List.of()).build();
        this.jwtAuthenticationToken = new JwtAuthenticationToken(jwt);
    }

    @Test
    void unsupportedFileTypeIsABadRequestWithMessage() {
        var file = new MockMultipartFile("file", "devices.csv", "text/csv", new byte[0]);

        assertThatThrownBy(() -> this.importerService.getImportDefinition(file))
                .isInstanceOf(ResourceManagementImportBadRequestException.class)
                .hasMessageContaining("Only .xlsx and .zip are supported");
    }

    @Test
    void unreadableImportFileIsABadRequestWithMessage() {
        var file = new MockMultipartFile("file", "devices.xlsx", "application/octet-stream", "no excel".getBytes());

        assertThatThrownBy(() -> this.importerService.getImportDefinition(file))
                .isInstanceOf(ResourceManagementImportBadRequestException.class)
                .hasMessageContaining("devices.xlsx");
    }

    @Test
    void aasxFailureWithoutMessageNamesResourceAndExceptionType() throws Exception {
        var resourceId = UUID.randomUUID();
        doThrow(new NullPointerException()).when(this.resourcesSubmodelManager)
                .addSubmodelsFromAASX(anyString(), any(InputStream.class));

        assertThatThrownBy(() -> this.importerService.importAasxFiles(this.jwtAuthenticationToken,
                importDefinitionWithAasxFor(resourceId)))
                .isInstanceOf(ResourceManagementImportRuntimeException.class)
                .hasMessageContaining(resourceId.toString())
                .hasMessageContaining("NullPointerException")
                .hasCauseInstanceOf(NullPointerException.class);
    }

    @Test
    void invalidAasxIsABadRequest() throws Exception {
        var resourceId = UUID.randomUUID();
        doThrow(new DeserializationException("broken XML")).when(this.resourcesSubmodelManager)
                .addSubmodelsFromAASX(anyString(), any(InputStream.class));

        assertThatThrownBy(() -> this.importerService.importAasxFiles(this.jwtAuthenticationToken,
                importDefinitionWithAasxFor(resourceId)))
                .isInstanceOf(ResourceManagementImportBadRequestException.class)
                .hasMessageContaining(resourceId.toString())
                .hasMessageContaining("broken XML");
    }

    /** An import definition whose only device is {@code resourceId}, with one AASX file for it. */
    private static ImportDefinition importDefinitionWithAasxFor(UUID resourceId) {
        var importDefinition = new ImportDefinition();
        importDefinition.setDevices(List.of(new ImportDevice.Builder().resourceId(resourceId).hostname("device").build()));
        importDefinition.setAasxFiles(Map.of(resourceId, List.of(new ByteArrayInputStream(new byte[0]))));
        return importDefinition;
    }
}
