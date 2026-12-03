package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.consul.client.ConsulNodesClient;
import org.eclipse.slm.common.consul.client.ConsulServicesClient;
import org.eclipse.slm.common.consul.model.catalog.CatalogRegistration;
import org.eclipse.slm.common.consul.model.catalog.Node;
import org.eclipse.slm.common.consul.model.catalog.NodeService;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Resources are no Consul nodes anymore (they live in the RM database), so the registrar registers a node of its own
 * per resource: Prometheus' consul_sd scrapes {@code <node address>:<service port>}.
 */
class PrometheusTargetRegistrarTest {

    private ConsulNodesClient nodes;
    private ConsulServicesClient services;
    private ResourceJpaRepository resourceJpaRepository;
    private PrometheusTargetRegistrar registrar;

    private final UUID resourceId = UUID.randomUUID();
    private final UUID capabilityId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        var factory = mock(ConsulClientFactory.class);
        var client = mock(ConsulClient.class);
        nodes = mock(ConsulNodesClient.class);
        services = mock(ConsulServicesClient.class);
        when(factory.createAdminClient()).thenReturn(client);
        when(client.nodes()).thenReturn(nodes);
        when(client.services()).thenReturn(services);
        resourceJpaRepository = mock(ResourceJpaRepository.class);
        registrar = new PrometheusTargetRegistrar(factory, resourceJpaRepository);
    }

    private void resource(String hostname, String ip) {
        var resource = new BasicResource(resourceId);
        resource.setHostname(hostname);
        resource.setIp(ip);
        when(resourceJpaRepository.findById(resourceId)).thenReturn(Optional.of(resource));
    }

    private CatalogRegistration registered() {
        var captor = ArgumentCaptor.forClass(CatalogRegistration.class);
        verify(nodes).registerEntity(captor.capture());
        return captor.getValue();
    }

    @Test
    void registersNodeOfTheResourceWithNodeExporterService() {
        resource("host-1", "10.0.0.5");

        registrar.register(resourceId, capabilityId, "9100");

        var registration = registered();
        assertThat(registration.getId()).isEqualTo(resourceId.toString());
        assertThat(registration.getNodeName()).isEqualTo(PrometheusTargetRegistrar.nodeName(resourceId));
        assertThat(registration.getAddress()).isEqualTo("10.0.0.5");
        assertThat(registration.getNodeMeta()).containsEntry("resource_id", resourceId.toString());
        assertThat(registration.getSkipNodeUpdate()).isNotEqualTo(Boolean.TRUE);
        var service = registration.getService();
        assertThat(service.getServiceName()).isEqualTo("node_exporter");
        assertThat(service.getPort()).isEqualTo(9100);
        assertThat(service.getTags()).containsExactly("prometheus");
        assertThat(service.getMeta()).containsEntry("resource_id", resourceId.toString())
                .containsEntry("registeredByCapabilityId", capabilityId.toString())
                // the capability service lookups match services by meta "capabilityId"; the target must not be found as one
                .doesNotContainKey("capabilityId");
        assertThat(service.getId()).isEqualTo(PrometheusTargetRegistrar.serviceId(resourceId).toString());
        verify(services, never()).registerService(any(), any());
    }

    @Test
    void usesTheHostnameIfTheResourceHasNoIp() {
        resource("host-1", " ");

        registrar.register(resourceId, capabilityId, "9100");

        assertThat(registered().getAddress()).isEqualTo("host-1");
    }

    @Test
    void failsForUnknownResourcesOrResourcesWithoutAddress() {
        when(resourceJpaRepository.findById(resourceId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> registrar.register(resourceId, capabilityId, "9100"))
                .isInstanceOf(IllegalStateException.class);

        resource(null, "");
        assertThatThrownBy(() -> registrar.register(resourceId, capabilityId, "9100"))
                .isInstanceOf(IllegalStateException.class);

        verify(nodes, never()).registerEntity(any());
    }

    @Test
    void rejectsInvalidPorts() {
        resource("host-1", "10.0.0.5");
        for (var port : List.of("abc", "0", "70000", "")) {
            assertThatThrownBy(() -> registrar.register(resourceId, capabilityId, port))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        verify(nodes, never()).registerEntity(any());
    }

    private NodeService nodeService(String name, Map<String, String> meta) {
        return new NodeService(UUID.randomUUID().toString(), name, null, List.of(), meta, null, null);
    }

    private void node() {
        when(nodes.getNodeById(resourceId)).thenReturn(Optional.of(
                new Node(PrometheusTargetRegistrar.nodeName(resourceId), resourceId, "10.0.0.5", null, null, null)));
    }

    @Test
    void deregisterRemovesTheNodeOfTheResource() {
        node();
        when(services.getNodeServicesByNodeId(resourceId)).thenReturn(List.of(
                nodeService("node_exporter", Map.of("registeredByCapabilityId", capabilityId.toString()))));

        registrar.deregister(resourceId, capabilityId);

        verify(nodes).deleteNodeByName(PrometheusTargetRegistrar.nodeName(resourceId));
    }

    @Test
    void deregisterDoesNothingWithoutNode() {
        when(nodes.getNodeById(resourceId)).thenReturn(Optional.empty());

        registrar.deregister(resourceId, capabilityId);

        // without a node the services must not be queried (ConsulServicesClient logs an error for unknown nodes)
        verify(services, never()).getNodeServicesByNodeId(any());
        verify(nodes, never()).deleteNodeByName(any());
    }

    @Test
    void deregisterDoesNothingWithoutMatchingService() {
        node();
        when(services.getNodeServicesByNodeId(resourceId)).thenReturn(List.of(
                nodeService("node_exporter", Map.of("registeredByCapabilityId", UUID.randomUUID().toString())),
                nodeService("other", Map.of("registeredByCapabilityId", capabilityId.toString()))));

        registrar.deregister(resourceId, capabilityId);

        verify(nodes, never()).deleteNodeByName(any());
    }
}
