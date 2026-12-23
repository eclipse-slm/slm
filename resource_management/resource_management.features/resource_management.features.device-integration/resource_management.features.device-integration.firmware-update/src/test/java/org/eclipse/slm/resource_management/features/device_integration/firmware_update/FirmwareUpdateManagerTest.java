package org.eclipse.slm.resource_management.features.device_integration.firmware_update;

import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEndpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProtocolInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementCollection;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClientFactory;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.resource_management.common.aas.ResourceAas;
import org.eclipse.slm.resource_management.common.credentials.ResourceCredentialsManager;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.resource_types.ResourceTypesManager;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.FirmwareUpdateStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FirmwareUpdateManagerTest {

    private static final String SOFTWARE_NAMEPLATE = "https://admin-shell.io/idta/SoftwareNameplate/1/0";

    private final ResourcesManager resourcesManager = mock(ResourcesManager.class);
    private final AasRepositoryClient aasRepository = mock(AasRepositoryClient.class);
    private final SubmodelRegistryClient submodelRegistry = mock(SubmodelRegistryClient.class);
    private final SubmodelRepositoryClient submodelRepository = mock(SubmodelRepositoryClient.class);
    private final KeycloakServiceClient keycloak = mock(KeycloakServiceClient.class);
    private final BasicResource resource = new BasicResource(UUID.randomUUID());
    private final JwtAuthenticationToken token = new JwtAuthenticationToken(Jwt.withTokenValue("token").header("alg", "none")
            .subject("caller").claim("realm_access", Map.of("roles", List.of("slm-system"))).build());
    private FirmwareUpdateManager manager;

    @BeforeEach
    void setUp() throws Exception {
        var aasRepositoryFactory = mock(AasRepositoryClientFactory.class, RETURNS_DEEP_STUBS);
        var submodelRegistryFactory = mock(SubmodelRegistryClientFactory.class, RETURNS_DEEP_STUBS);
        var submodelRepositoryFactory = mock(SubmodelRepositoryClientFactory.class, RETURNS_DEEP_STUBS);
        when(aasRepositoryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(aasRepository);
        when(submodelRegistryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(submodelRegistry);
        when(submodelRepositoryFactory.clientBuilder().apiVersion(any()).build()).thenReturn(submodelRepository);
        when(submodelRepository.baseUrl()).thenReturn("http://aas-environment:8081/aas/environment");
        when(keycloak.getJwtAuthentication()).thenReturn(token);
        manager = new FirmwareUpdateManager("https://slm.example.org/resource-management", resourcesManager,
                mock(ResourceTypesManager.class), mock(FirmwareUpdateJobJpaRepository.class), aasRepositoryFactory,
                submodelRegistryFactory, submodelRepositoryFactory, mock(MinioClient.class), keycloak,
                mock(ResourceCredentialsManager.class));

        resource.setFirmwareVersion("1.0.0");
        when(aasRepository.findShell(ResourceAas.createAasIdFromResourceId(resource.getId())))
                .thenReturn(Optional.of(new DefaultAssetAdministrationShell.Builder()
                        .submodels(List.of(reference(KeyTypes.SUBMODEL, "nameplate-2"), reference(KeyTypes.SUBMODEL, "nameplate-1"))).build()));
        softwareNameplate("nameplate-1", "1.0.0", "2026-01-01");
        softwareNameplate("nameplate-2", "2.0.0", "2026-06-01");
    }

    /**
     * The token of the service account has no authorities (as KeycloakServiceClient creates it), and Traefik rejects it
     * at the external URL of the AAS.
     */
    @Test
    void systemFlowsReadTheResourceAsSystemAndTheNameplatesInternally() {
        when(resourcesManager.getResourceById(eq(resource.getId()), argThat(c -> c.isSystem() && !c.isAdmin()), eq(AccessMode.READ))).thenReturn(Optional.of(resource));
        when(resourcesManager.getResourceByIdOrThrow(any(), any())).thenThrow(new ResourceNotFoundException(resource.getId()));

        var information = manager.getUpdateInformationOfResource(resource.getId());

        assertThat(information.getAvailableFirmwareVersions()).extracting("version").containsExactly("2.0.0", "1.0.0");
        assertThat(information.getCurrentFirmwareVersion().getVersion()).isEqualTo("1.0.0");
        assertThat(information.getFirmwareUpdateStatus()).isEqualTo(FirmwareUpdateStatus.UPDATE_AVAILABLE);
    }

    @Test
    void usersNeedReadAccess() {
        when(resourcesManager.getResourceByIdOrThrow(any(), any())).thenThrow(new ResourceNotFoundException(resource.getId()));
        assertThatThrownBy(() -> manager.getUpdateInformationOfResource(resource.getId(), token))
                .isInstanceOf(ResourceNotFoundException.class);

        when(resourcesManager.getResourceById(eq(resource.getId()), any(), eq(AccessMode.READ))).thenReturn(Optional.of(resource));
        assertThat(manager.getUpdateInformationOfResource(resource.getId(), token).getCurrentFirmwareVersion().getVersion()).isEqualTo("1.0.0");
    }

    private void softwareNameplate(String id, String version, String releaseDate) {
        var descriptor = new DefaultSubmodelDescriptor.Builder().id(id)
                .semanticId(reference(KeyTypes.GLOBAL_REFERENCE, SOFTWARE_NAMEPLATE))
                .endpoints(new DefaultEndpoint.Builder()._interface("SUBMODEL-3.0")
                        .protocolInformation(new DefaultProtocolInformation.Builder()
                                .href("https://slm.example.org:443/aas/environment/submodels/" + id).build()).build())
                .build();
        when(submodelRegistry.findSubmodelDescriptor(id)).thenReturn(Optional.of(descriptor));
        when(submodelRepository.findSubmodel(id)).thenReturn(Optional.of(new DefaultSubmodel.Builder().id(id)
                .submodelElements(new DefaultSubmodelElementCollection.Builder().idShort("SoftwareNameplateType")
                        .value(List.of(new DefaultProperty.Builder().idShort("Version").value(version).build(),
                                new DefaultProperty.Builder().idShort("ReleaseDate").value(releaseDate).build())).build())
                .build()));
    }

    private static Reference reference(KeyTypes type, String value) {
        return new DefaultReference.Builder().type(ReferenceTypes.EXTERNAL_REFERENCE)
                .keys(new DefaultKey.Builder().type(type).value(value).build()).build();
    }
}
