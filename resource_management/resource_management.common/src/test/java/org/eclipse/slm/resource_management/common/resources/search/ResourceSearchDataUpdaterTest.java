package org.eclipse.slm.resource_management.common.resources.search;

import com.sun.net.httpserver.HttpServer;
import org.eclipse.digitaltwin.aas4j.v3.model.Endpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultAssetAdministrationShell;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEndpoint;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultKey;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultLangStringTextType;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultMultiLanguageProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProperty;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProtocolInformation;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultReference;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodel;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelElementCollection;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelrepository.SubmodelRepositoryClient;
import org.eclipse.slm.aas.submodeltemplates.IDTASubmodelTemplates;
import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResourceSearchDataUpdaterTest {

    private static final String REPOSITORY = "http://aas-environment:8081";

    private final ResourceSearchDataRepository searchData = mock(ResourceSearchDataRepository.class);
    private final ResourceJpaRepository resources = mock(ResourceJpaRepository.class);
    private final AasRepositoryClient shells = mock(AasRepositoryClient.class);
    private final SubmodelRegistryClient registry = mock(SubmodelRegistryClient.class);
    private final SubmodelRepositoryClient submodels = mock(SubmodelRepositoryClient.class);

    private final Map<UUID, ResourceSearchData> saved = new HashMap<>();
    private final List<SubmodelDescriptor> descriptors = new ArrayList<>();
    private final List<BasicResource> devices = new ArrayList<>();
    private final Map<UUID, List<String>> references = new HashMap<>();
    private ResourceSearchDataUpdater updater;

    @BeforeEach
    void setUp() {
        when(submodels.baseUrl()).thenReturn(REPOSITORY);
        when(searchData.findById(any())).thenAnswer(i -> Optional.ofNullable(saved.get(i.<UUID>getArgument(0))));
        when(searchData.save(any())).thenAnswer(i -> {
            ResourceSearchData data = i.getArgument(0);
            saved.put(data.getResourceId(), data);
            return data;
        });
        when(registry.streamAllSubmodelDescriptors()).thenAnswer(i -> descriptors.stream());
        when(registry.findSubmodelDescriptor(anyString())).thenAnswer(i ->
                descriptors.stream().filter(d -> d.getId().equals(i.getArgument(0))).findAny());
        when(resources.findAll()).thenAnswer(i -> List.copyOf(devices));
        when(resources.findById(any())).thenAnswer(i -> devices.stream().filter(d -> d.getId().equals(i.getArgument(0))).findAny());
        when(shells.streamAllShells()).thenAnswer(i -> devices.stream().map(d -> shell(d.getId())));
        when(shells.findShell(anyString())).thenAnswer(i -> devices.stream().map(d -> shell(d.getId()))
                .filter(s -> s.getId().equals(i.getArgument(0))).findAny());
        updater = new ResourceSearchDataUpdater(searchData, resources, shells, registry, submodels,
                new StaticListableBeanFactory().getBeanProvider(KeycloakServiceClient.class),
                "https://slm.example/resource-management", new String[]{"aas-environment"}, Duration.ZERO);
    }

    private org.eclipse.digitaltwin.aas4j.v3.model.AssetAdministrationShell shell(UUID resourceId) {
        return new DefaultAssetAdministrationShell.Builder().id("Resource_" + resourceId)
                .submodels(references.getOrDefault(resourceId, List.of()).stream()
                        .map(id -> reference(KeyTypes.SUBMODEL, id)).toList())
                .build();
    }

    private static Reference reference(KeyTypes type, String value) {
        return new DefaultReference.Builder().type(ReferenceTypes.MODEL_REFERENCE)
                .keys(new DefaultKey.Builder().type(type).value(value).build()).build();
    }

    private UUID device(String firmwareVersion, String... submodelIds) {
        var device = new BasicResource(UUID.randomUUID());
        device.setFirmwareVersion(firmwareVersion);
        devices.add(device);
        references.put(device.getId(), List.of(submodelIds));
        return device.getId();
    }

    private void submodel(Submodel submodel, String semanticId) {
        descriptors.add(new DefaultSubmodelDescriptor.Builder().id(submodel.getId())
                .semanticId(reference(KeyTypes.GLOBAL_REFERENCE, semanticId))
                .endpoints(new DefaultEndpoint.Builder()._interface("SUBMODEL-3.0")
                        .protocolInformation(new DefaultProtocolInformation.Builder()
                                .href(REPOSITORY + "/submodels/x").build()).build())
                .build());
        when(submodels.findSubmodel(submodel.getId())).thenReturn(Optional.of(submodel));
    }

    private void nameplate(String id, String designation, String manufacturer) {
        submodel(new DefaultSubmodel.Builder().id(id)
                .submodelElements(new DefaultMultiLanguageProperty.Builder().idShort("ManufacturerProductDesignation")
                        .value(new DefaultLangStringTextType.Builder().language("de").text("Steuerung").build())
                        .value(new DefaultLangStringTextType.Builder().language("en").text(designation).build()).build())
                .submodelElements(new DefaultProperty.Builder().idShort("ManufacturerName").value(manufacturer).build())
                .build(), IDTASubmodelTemplates.NAMEPLATE_V3_SUBMODEL_SEMANTIC_ID);
    }

    private void softwareNameplate(String id, String version, String date) {
        submodel(new DefaultSubmodel.Builder().id(id)
                .submodelElements(new DefaultSubmodelElementCollection.Builder().idShort("SoftwareNameplateType")
                        .value(new DefaultProperty.Builder().idShort("Version").value(version).build())
                        .value(new DefaultProperty.Builder().idShort("ReleaseDate").value(date).build())
                        .build())
                .build(), IDTASubmodelTemplates.SOFTWARE_NAMEPLATE_SUBMODEL_SEMANTIC_ID);
    }

    @Test
    void readsProductManufacturerAndAvailableUpdate() {
        nameplate("np", "PLC X", "Acme");
        softwareNameplate("v1", "1.0", "2025-01-01");
        softwareNameplate("v2", "2.0", "2026-01-01");
        var old = device("1.0", "np", "v1", "v2");
        var current = device("2.0", "np", "v1", "v2");
        var unknown = device("0.9", "np", "v1", "v2");

        updater.refreshAll();

        assertThat(saved.get(old)).satisfies(data -> {
            assertThat(data.getProduct()).isEqualTo("PLC X");
            assertThat(data.getManufacturer()).isEqualTo("Acme");
            assertThat(data.getAvailableFirmwareVersion()).isEqualTo("2.0");
        });
        assertThat(saved.get(current).getAvailableFirmwareVersion()).isNull();
        assertThat(saved.get(unknown).getAvailableFirmwareVersion()).isNull();
        // shared by the devices of a type: read once
        verify(submodels, times(1)).findSubmodel("v1");
    }

    @Test
    void changesAreReadAgainAndUnchangedDataIsNotWritten() {
        nameplate("np", "PLC X", "N/A");
        var id = device(null, "np");
        updater.refresh(id);
        assertThat(saved.get(id).getManufacturer()).isNull();
        updater.refresh(id);
        verify(searchData, times(1)).save(any());

        descriptors.clear();
        nameplate("np", "PLC Y", "Acme");
        updater.refresh(id);

        assertThat(saved.get(id).getProduct()).isEqualTo("PLC Y");
        assertThat(saved.get(id).getManufacturer()).isEqualTo("Acme");
    }

    @Test
    void valuesStayWhenTheServerDoesNotAnswer() {
        nameplate("np", "PLC X", "Acme");
        softwareNameplate("v1", "1.0", "2025-01-01");
        softwareNameplate("v2", "2.0", "2026-01-01");
        var id = device("1.0", "np", "v1", "v2");
        updater.refresh(id);

        when(submodels.findSubmodel(anyString())).thenThrow(new IllegalStateException("down"));
        updater.refresh(id);

        assertThat(saved.get(id).getProduct()).isEqualTo("PLC X");
        assertThat(saved.get(id).getAvailableFirmwareVersion()).isEqualTo("2.0");
    }

    @Test
    void startReadsOnlyDevicesWithoutData() {
        nameplate("np", "PLC X", "Acme");
        var known = device(null, "np");
        var missing = device(null, "np");
        when(searchData.findResourceIdsWithoutData()).thenReturn(Set.of(missing));

        updater.readMissing();

        assertThat(saved).containsOnlyKeys(missing);
        assertThat(saved).doesNotContainKey(known);

        when(searchData.findResourceIdsWithoutData()).thenReturn(Set.of());
        updater.readMissing();
        verify(shells, times(1)).streamAllShells();
        verify(searchData, never()).deleteAllById(any());
    }

    @Test
    void theTokenIsSentOnlyIfEveryEndpointIsTrusted() throws Exception {
        var keycloak = mock(KeycloakServiceClient.class);
        when(keycloak.getJwtAuthentication()).thenReturn(new JwtAuthenticationToken(
                Jwt.withTokenValue("secret").header("alg", "none").claim("sub", "rm").build()));
        var beans = new StaticListableBeanFactory();
        beans.addBean("keycloak", keycloak);
        var authorizations = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            var port = server.getAddress().getPort();
            updater = new ResourceSearchDataUpdater(searchData, resources, shells, registry, submodels,
                    beans.getBeanProvider(KeycloakServiceClient.class), "https://slm.example/resource-management",
                    new String[]{"localhost:" + port}, Duration.ZERO);
            var trusted = endpoint("SUBMODEL-3.0", "http://localhost:" + port + "/submodels/x");
            // The client takes the first submodel endpoint, not the first endpoint
            var other = endpoint("OTHER-1.0", "http://localhost:" + port + "/submodels/x");
            var foreign = endpoint("SUBMODEL-3.0", "http://127.0.0.1:" + port + "/submodels/x");

            remoteNameplate("own", trusted);
            device("1.0", "own");
            updater.refreshAll();
            assertThat(authorizations).isNotEmpty().allMatch("Bearer secret"::equals);

            authorizations.clear();
            descriptors.clear();
            remoteNameplate("mixed", other, foreign);
            devices.clear();
            device("1.0", "mixed");
            updater.refreshAll();
            assertThat(authorizations).isNotEmpty().allMatch("null"::equals);
        } finally {
            server.stop(0);
        }
    }

    private static Endpoint endpoint(String type, String url) {
        return new DefaultEndpoint.Builder()._interface(type)
                .protocolInformation(new DefaultProtocolInformation.Builder().href(url).build()).build();
    }

    private void remoteNameplate(String id, Endpoint... endpoints) {
        descriptors.add(new DefaultSubmodelDescriptor.Builder().id(id)
                .semanticId(reference(KeyTypes.GLOBAL_REFERENCE, IDTASubmodelTemplates.NAMEPLATE_V3_SUBMODEL_SEMANTIC_ID))
                .endpoints(List.of(endpoints)).build());
    }
}
