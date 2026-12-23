package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.core.id.IdEncoder;
import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.aas.server.core.handler.AasEndpointHandler;
import org.eclipse.slm.aas.server.core.http.AasRequest;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.resource_management.common.aas.submodels.deviceinfo.DeviceInfoSubmodelProvider;
import org.eclipse.slm.resource_management.common.resource_types.ResourceTypesManager;
import org.eclipse.slm.resource_management.common.resource_types.aas.shells.ResourceTypesAas;
import org.eclipse.slm.resource_management.common.resource_types.aas.shells.ResourceTypesShellProvider;
import org.eclipse.slm.resource_management.common.resource_types.aas.submodels.ResourceTypeSubmodelProvider;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.Mockito.doThrow;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The providers and the endpoints that replace the aas.repositories controllers of the Resource Management. */
class ResourcesAasEndpointsTest {

    private final UUID resourceId = UUID.randomUUID();

    private ResourceAccess resources;

    private DeviceInfoSubmodelProvider deviceInfo;

    private AasEndpointHandler resourcesHandler;

    private ResourceSubmodelValues submodelValues;

    private AasEndpointHandler resourceTypesHandler;

    @BeforeEach
    void setUp() {
        resources = mock(ResourceAccess.class);
        deviceInfo = new DeviceInfoSubmodelProvider(resources);

        var resource = mock(BasicResource.class);
        when(resource.getId()).thenReturn(resourceId);
        when(resource.getAssetId()).thenReturn("asset-1");
        when(resources.find(resourceId)).thenReturn(Optional.of(resource));
        when(resources.find(any())).thenAnswer(invocation ->
                resourceId.equals(invocation.getArgument(0)) ? Optional.of(resource) : Optional.empty());

        var resourcesEndpoint = AasEndpoint.builder("/resources")
                .apiVersion(ApiVersion.V3_0)
                .shells(new ResourceShellProvider(resources))
                .submodels(deviceInfo)
                .build();
        resourcesHandler = AasEndpointHandler.of(resourcesEndpoint);
        submodelValues = new ResourceSubmodelValues(resourcesEndpoint, (SubmodelRegistryClient) null);

        var resourceTypesManager = mock(ResourceTypesManager.class);
        var resourceType = new ResourceType("Pi", "Raspberry");
        when(resourceTypesManager.getResourceTypes()).thenReturn(List.of(resourceType));
        var resourceTypeEndpoint = AasEndpoint.builder("/resources/types")
                .apiVersion(ApiVersion.V3_0)
                .shells(new ResourceTypesShellProvider())
                .shellRepository(false)
                .aasService(ResourceTypesAas.RESOURCE_TYPE_AAS_ID)
                .submodels(new ResourceTypeSubmodelProvider(resourceTypesManager))
                .build();
        resourceTypesHandler = AasEndpointHandler.of(resourceTypeEndpoint);
    }

    private static int status(AasEndpointHandler handler, String path) {
        return handler.handle(AasRequest.builder().method("GET").rawPath(path).build()).status();
    }

    private static String body(AasEndpointHandler handler, String path) {
        return new String(handler.handle(AasRequest.builder().method("GET").rawPath(path).build()).bodyBytes());
    }

    @Test
    void deviceInfoProviderClaimsOnlyItsOwnIds() {
        assertThat(deviceInfo.handles("DeviceInfo-" + resourceId)).isTrue();
        assertThat(deviceInfo.handles("DeviceInfo-not-a-uuid")).isFalse();
        assertThat(deviceInfo.handles("Nameplate-" + resourceId)).isFalse();
    }

    @Test
    void deviceInfoSubmodelIsGeneratedForAnExistingResourceOnly() {
        var ctx = RequestContext.of(ApiVersion.V3_0);

        assertThat(deviceInfo.getSubmodel("DeviceInfo-" + resourceId, ctx)).isPresent();
        assertThat(deviceInfo.getSubmodel("DeviceInfo-" + UUID.randomUUID(), ctx)).isEmpty();
    }

    @Test
    void deviceInfoBelongsToTheShellOfItsResource() {
        var ctx = RequestContext.of(ApiVersion.V3_0);

        assertThat(deviceInfo.submodelIdsOf(ResourceAas.createAasIdFromResourceId(resourceId), ctx))
                .containsExactly("DeviceInfo-" + resourceId);
        assertThat(deviceInfo.submodelIdsOf("SomethingElse", ctx)).isEmpty();
    }

    @Test
    void resourceSubmodelIsServedAtTheSpecificationPath() {
        var submodelId = IdEncoder.encode("DeviceInfo-" + resourceId);

        assertThat(status(resourcesHandler, "/resources/submodels/" + submodelId)).isEqualTo(200);
        assertThat(status(resourcesHandler, "/resources/submodels/" + submodelId + "/$value")).isEqualTo(200);
        assertThat(status(resourcesHandler, "/resources/submodels/" + IdEncoder.encode("DeviceInfo-" + UUID.randomUUID())))
                .isEqualTo(404);
    }

    @Test
    void resourceShellListsItsDeviceInfoSubmodel() {
        var shellPath = "/resources/shells/" + IdEncoder.encode(ResourceAas.createAasIdFromResourceId(resourceId));

        assertThat(status(resourcesHandler, shellPath)).isEqualTo(200);
        assertThat(body(resourcesHandler, shellPath + "/submodel-refs")).contains("DeviceInfo-" + resourceId);
        assertThat(status(resourcesHandler, shellPath + "/submodels/" + IdEncoder.encode("DeviceInfo-" + resourceId)))
                .isEqualTo(200);
    }

    @Test
    void submodelValuesOfAResourceAreCollectedByIdShort() {
        var values = submodelValues.collect(resourceId, null);

        assertThat(values).containsKey("DeviceInfo");
        assertThat(values.get("DeviceInfo")).containsEntry("id", "DeviceInfo-" + resourceId).containsKey("valuesOnlyMap");
    }

    @Test
    void submodelValuesAreFilteredByIdShort() {
        assertThat(submodelValues.collect(resourceId, null, Set.of("DeviceInfo"))).containsOnlyKeys("DeviceInfo");
        assertThat(submodelValues.collect(resourceId, null, Set.of("Nameplate"))).isEmpty();
    }

    @Test
    void submodelsWhoseDescriptorNamesAnotherIdShortAreNotRead() {
        var registry = mock(SubmodelRegistryClient.class);
        var descriptor = new DefaultSubmodelDescriptor.Builder().id("DeviceInfo-" + resourceId).idShort("DeviceInfo").build();
        when(registry.findSubmodelDescriptor("DeviceInfo-" + resourceId)).thenReturn(Optional.of(descriptor));
        var provider = spy(new DeviceInfoSubmodelProvider(resources));
        var endpoint = AasEndpoint.builder("/resources")
                .apiVersion(ApiVersion.V3_0)
                .shells(new ResourceShellProvider(resources))
                .submodels(provider)
                .build();
        var values = new ResourceSubmodelValues(endpoint, registry);

        assertThat(values.collect(resourceId, null, Set.of("Nameplate"))).isEmpty();
        verify(provider, never()).getSubmodel(any(), any());

        assertThat(values.collect(resourceId, null, Set.of("DeviceInfo"))).containsOnlyKeys("DeviceInfo");
    }

    @Test
    void aDescriptorWhoseIdShortIsTheSubmodelIdDoesNotExcludeTheSubmodel() {
        var registry = mock(SubmodelRegistryClient.class);
        var submodelId = "DeviceInfo-" + resourceId;
        var descriptor = new DefaultSubmodelDescriptor.Builder().id(submodelId).idShort(submodelId).build();
        when(registry.findSubmodelDescriptor(submodelId)).thenReturn(Optional.of(descriptor));
        var values = new ResourceSubmodelValues(AasEndpoint.builder("/resources")
                .apiVersion(ApiVersion.V3_0)
                .shells(new ResourceShellProvider(resources))
                .submodels(deviceInfo)
                .build(), registry);

        assertThat(values.collect(resourceId, null, Set.of("DeviceInfo"))).containsOnlyKeys("DeviceInfo");
        assertThat(values.collect(resourceId, null, Set.of("Nameplate"))).isEmpty();
    }

    @Test
    void aFailingRegistryFallsBackToTheMetadata() {
        var registry = mock(SubmodelRegistryClient.class);
        when(registry.findSubmodelDescriptor(any())).thenThrow(new IllegalStateException("registry down"));
        var values = new ResourceSubmodelValues(AasEndpoint.builder("/resources")
                .apiVersion(ApiVersion.V3_0)
                .shells(new ResourceShellProvider(resources))
                .submodels(deviceInfo)
                .build(), registry);

        assertThat(values.collect(resourceId, null, Set.of("DeviceInfo"))).containsOnlyKeys("DeviceInfo");
        assertThat(values.collect(resourceId, null, Set.of("Nameplate"))).isEmpty();
    }

    @Test
    void submodelValuesRefusedBecauseOfOverloadAreNotLeftOutSilently() {
        var provider = spy(new DeviceInfoSubmodelProvider(resources));
        doThrow(new org.eclipse.slm.aas.server.core.error.ServiceUnavailableException("Too many remote reads at once"))
                .when(provider).getSubmodel(any(), any());
        var values = new ResourceSubmodelValues(AasEndpoint.builder("/resources")
                .apiVersion(ApiVersion.V3_0)
                .shells(new ResourceShellProvider(resources))
                .submodels(provider)
                .build(), (SubmodelRegistryClient) null);

        assertThatThrownBy(() -> values.collect(resourceId, null))
                .isInstanceOfSatisfying(SubmodelsOverloadedException.class,
                        e -> assertThat(e.getSubmodelIds()).containsExactly("DeviceInfo-" + resourceId));
    }

    @Test
    void submodelValuesOfAnUnknownResourceAreNotFound() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> submodelValues.collect(UUID.randomUUID(), null))
                .isInstanceOf(ShellNotFoundException.class);
    }

    @Test
    void resourceTypesAasServiceIsServedAtAas() {
        assertThat(status(resourceTypesHandler, "/resources/types/aas")).isEqualTo(200);
        assertThat(body(resourceTypesHandler, "/resources/types/aas/submodel-refs")).contains("ResourceType-Raspberry-Pi");
        assertThat(status(resourceTypesHandler,
                "/resources/types/aas/submodels/" + IdEncoder.encode("ResourceType-Raspberry-Pi"))).isEqualTo(200);
        assertThat(status(resourceTypesHandler,
                "/resources/types/aas/submodels/" + IdEncoder.encode("ResourceType-Unknown-Type"))).isEqualTo(404);
        assertThat(status(resourceTypesHandler, "/resources/types/shells")).isNotEqualTo(200);
    }
}
