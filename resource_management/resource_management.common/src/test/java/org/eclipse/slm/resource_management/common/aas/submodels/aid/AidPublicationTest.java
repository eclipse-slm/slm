package org.eclipse.slm.resource_management.common.aas.submodels.aid;

import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.slm.aas.clients.shellrepository.AasRepositoryClient;
import org.eclipse.slm.aas.clients.shellservice.AasServiceClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.submodeltemplates.aid.AidInterfaceSpec;
import org.eclipse.slm.aas.submodeltemplates.aid.AidProtocol;
import org.eclipse.slm.aas.submodeltemplates.aid.AidSecurityScheme;
import org.eclipse.slm.aas.server.core.endpoint.AasChangeEvent;
import org.eclipse.slm.aas.server.core.endpoint.AasChangePublisher;
import org.eclipse.slm.aas.server.core.endpoint.AasEndpoint;
import org.eclipse.slm.aas.server.core.provider.RequestContext;
import org.eclipse.slm.aas.core.version.ApiVersion;
import org.eclipse.slm.resource_management.common.aas.ResourceAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AidPublicationTest {

    private final UUID resourceId = UUID.randomUUID();
    private final List<AidInterfaceSpec> interfaces = new ArrayList<>();
    private final List<AasChangeEvent> events = new CopyOnWriteArrayList<>();
    private final SubmodelRegistryClient registry = mock(SubmodelRegistryClient.class);
    private final AasRepositoryClient shells = mock(AasRepositoryClient.class);
    private final AasServiceClient shell = mock(AasServiceClient.class);
    private AidSubmodelProvider provider;
    private AidPublication publication;

    @BeforeEach
    void setUp() {
        var source = new ResourceServiceInterfaces() {
            @Override
            public List<AidInterfaceSpec> interfacesOf(UUID id) {
                return id.equals(resourceId) ? List.copyOf(interfaces) : List.of();
            }

            @Override
            public Set<UUID> resourcesWithInterfaces() {
                return interfaces.isEmpty() ? Set.of() : Set.of(resourceId);
            }
        };
        var beans = new StaticListableBeanFactory();
        beans.addBean("source", source);
        provider = new AidSubmodelProvider(mock(ResourceAccess.class), beans.getBeanProvider(ResourceServiceInterfaces.class));
        var endpoint = AasEndpoint.builder("/resources").apiVersion(ApiVersion.V3_0).submodels(provider).build();
        beans.addBean("publisher", new AasChangePublisher(List.of(events::add)));
        when(shells.shell(anyString())).thenReturn(shell);
        publication = new AidPublication(provider, endpoint, beans.getBeanProvider(AasChangePublisher.class), registry, shells,
                URI.create("https://slm.example:443/resource-management"));
        publication.setRetryDelay(Duration.ofMillis(1));
    }

    private static AidInterfaceSpec metrics(int port) {
        return new AidInterfaceSpec("node_exporter__metrics", "node_exporter", AidProtocol.HTTP, "10.0.0.5", port,
                "/metrics", "text/plain", List.of("https://eclipse.dev/slm/aas/purposes/prometheus-metrics"),
                AidSecurityScheme.NOSEC, List.of());
    }

    @Test
    void mergesTheInterfacesOfAllSourcesAndKeepsTheFirstOfADuplicate() {
        var other = new ResourceServiceInterfaces() {
            @Override
            public List<AidInterfaceSpec> interfacesOf(UUID id) {
                return List.of(metrics(9999),
                        new AidInterfaceSpec("device__command", "command", AidProtocol.TCP, "10.0.0.5", 3000, null, null,
                                List.of(), AidSecurityScheme.NOSEC, List.of()));
            }

            @Override
            public Set<UUID> resourcesWithInterfaces() {
                return Set.of(UUID.randomUUID());
            }
        };
        var beans = new StaticListableBeanFactory();
        beans.addBean("a", (ResourceServiceInterfaces) new ResourceServiceInterfaces() {
            @Override
            public List<AidInterfaceSpec> interfacesOf(UUID id) {
                return List.of(metrics(9100));
            }

            @Override
            public Set<UUID> resourcesWithInterfaces() {
                return Set.of(resourceId);
            }
        });
        beans.addBean("b", other);
        var merged = new AidSubmodelProvider(mock(ResourceAccess.class), beans.getBeanProvider(ResourceServiceInterfaces.class));

        var submodel = merged.build(resourceId).orElseThrow();
        assertThat(submodel.getSubmodelElements()).extracting(e -> e.getIdShort())
                .containsExactly("node_exporter__metrics", "device__command");
        assertThat(merged.resourcesWithInterfaces()).hasSize(2).contains(resourceId);
    }

    @Test
    void firstInterfacesRegisterAndPublishCreatedThenUpdatedThenDeleted() throws Exception {
        interfaces.add(metrics(9100));
        publication.onProvidedServicesChanged(new ProvidedServicesChangedEvent(resourceId));
        publication.awaitIdle();

        var descriptor = ArgumentCaptor.forClass(SubmodelDescriptor.class);
        verify(registry).upsertSubmodelDescriptor(descriptor.capture());
        assertThat(descriptor.getValue().getId()).isEqualTo("AssetInterfacesDescription-" + resourceId);
        assertThat(descriptor.getValue().getSemanticId().getKeys().get(0).getValue())
                .isEqualTo("https://admin-shell.io/idta/AssetInterfacesDescription/1/2/Submodel");
        assertThat(descriptor.getValue().getEndpoints().get(0).getProtocolInformation().getHref())
                .startsWith("https://slm.example:443/resource-management/resources/submodels/");
        verify(shell).postSubmodelReference(any(Reference.class));
        assertThat(events).singleElement().satisfies(e -> {
            assertThat(e.type()).isEqualTo(AasChangeEvent.Type.SUBMODEL_CREATED);
            assertThat(e.submodel()).hasValueSatisfying(s -> assertThat(s.getSubmodelElements()).hasSize(1));
        });
        assertThat(provider.submodelIdsOf("Resource_" + resourceId, RequestContext.of(ApiVersion.V3_0)))
                .containsExactly("AssetInterfacesDescription-" + resourceId);

        interfaces.set(0, metrics(9101));
        publication.onProvidedServicesChanged(new ProvidedServicesChangedEvent(resourceId));
        publication.awaitIdle();
        assertThat(events.get(1).type()).isEqualTo(AasChangeEvent.Type.SUBMODEL_UPDATED);

        interfaces.clear();
        publication.onProvidedServicesChanged(new ProvidedServicesChangedEvent(resourceId));
        publication.awaitIdle();
        verify(registry).deleteSubmodelDescriptor("AssetInterfacesDescription-" + resourceId);
        verify(shell).deleteSubmodelReference("AssetInterfacesDescription-" + resourceId);
        assertThat(events.get(2).type()).isEqualTo(AasChangeEvent.Type.SUBMODEL_DELETED);
        assertThat(events.get(2).submodel()).hasValueSatisfying(s -> assertThat(s.getSemanticId()).isEqualTo(AidPublication.SEMANTIC_ID));
        assertThat(provider.submodelIdsOf("Resource_" + resourceId, RequestContext.of(ApiVersion.V3_0))).isEmpty();
    }

    @Test
    void aResourceWithoutInterfacesPublishesNothing() throws Exception {
        publication.onProvidedServicesChanged(new ProvidedServicesChangedEvent(resourceId));
        publication.awaitIdle();

        verify(registry, never()).upsertSubmodelDescriptor(any());
        verify(registry, never()).deleteSubmodelDescriptor(any());
        assertThat(events).isEmpty();
    }

    @Test
    void registryErrorsAreRetried() throws Exception {
        interfaces.add(metrics(9100));
        when(registry.upsertSubmodelDescriptor(any())).thenThrow(new RuntimeException("down")).thenReturn(null);

        publication.onProvidedServicesChanged(new ProvidedServicesChangedEvent(resourceId));
        publication.awaitIdle();

        verify(registry, org.mockito.Mockito.times(2)).upsertSubmodelDescriptor(any());
        assertThat(events).hasSize(1);
    }

    @Test
    void reconcileRegistersExistingAndRemovesOrphanedDescriptorsOfThisServiceOnly() throws Exception {
        interfaces.add(metrics(9100));
        var orphan = UUID.randomUUID();
        var foreign = UUID.randomUUID();
        when(registry.streamAllSubmodelDescriptors(500)).thenReturn(Stream.of(
                descriptor("AssetInterfacesDescription-" + orphan,
                        "https://slm.example:443/resource-management/resources/submodels/xyz"),
                descriptor("AssetInterfacesDescription-" + foreign, "http://elsewhere:8081/submodels/abc")));

        publication.onStart();
        publication.awaitIdle();

        verify(registry).upsertSubmodelDescriptor(any());
        verify(registry).deleteSubmodelDescriptor("AssetInterfacesDescription-" + orphan);
        verify(registry, never()).deleteSubmodelDescriptor("AssetInterfacesDescription-" + foreign);
        assertThat(events).isEmpty();
    }

    private static SubmodelDescriptor descriptor(String id, String href) {
        return new org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultSubmodelDescriptor.Builder()
                .id(id)
                .endpoints(new org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultEndpoint.Builder()
                        ._interface("SUBMODEL-3.0")
                        .protocolInformation(new org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultProtocolInformation.Builder()
                                .href(href).build())
                        .build())
                .build();
    }
}
