package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.consul.client.ConsulServicesClient;
import org.eclipse.slm.common.consul.model.catalog.CatalogRegistration;
import org.eclipse.slm.common.consul.model.catalog.NodeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PrometheusTargetRegistrarTest {

    private ConsulServicesClient services;
    private PrometheusTargetRegistrar registrar;
    private final UUID resourceId = UUID.randomUUID();
    private final UUID capabilityId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        var factory = mock(ConsulClientFactory.class);
        var client = mock(ConsulClient.class);
        services = mock(ConsulServicesClient.class);
        when(factory.createAdminClient()).thenReturn(client);
        when(client.services()).thenReturn(services);
        registrar = new PrometheusTargetRegistrar(factory);
    }

    @Test
    void registersNodeExporterWithPrometheusTag() {
        registrar.register(resourceId, capabilityId, "9100");

        var captor = ArgumentCaptor.forClass(CatalogRegistration.Service.class);
        verify(services).registerService(org.mockito.ArgumentMatchers.eq(resourceId), captor.capture());
        var service = captor.getValue();
        assertThat(service.getServiceName()).isEqualTo("node_exporter");
        assertThat(service.getPort()).isEqualTo(9100);
        assertThat(service.getTags()).containsExactly("prometheus");
        assertThat(service.getMeta()).containsEntry("resource_id", resourceId.toString())
                .containsEntry("registeredByCapabilityId", capabilityId.toString())
                // the capability service lookups match services by meta "capabilityId"; the target must not be found as one
                .doesNotContainKey("capabilityId");
        assertThat(service.getId()).isEqualTo(PrometheusTargetRegistrar.serviceId(resourceId).toString());
    }

    @Test
    void rejectsInvalidPorts() {
        for (var port : List.of("abc", "0", "70000", "")) {
            assertThatThrownBy(() -> registrar.register(resourceId, capabilityId, port))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        verify(services, never()).registerService(any(), any());
    }

    private NodeService nodeService(String name, Map<String, String> meta) {
        return new NodeService(UUID.randomUUID().toString(), name, null, List.of(), meta, null, null);
    }

    @Test
    void deregistersNodeExporterOfTheCapability() {
        when(services.getNodeServicesByNodeId(resourceId)).thenReturn(List.of(
                nodeService("node_exporter", Map.of("registeredByCapabilityId", capabilityId.toString()))));

        registrar.deregister(resourceId, capabilityId);

        verify(services).removeServiceByName(resourceId, "node_exporter");
    }

    @Test
    void deregisterDoesNothingWithoutMatchingService() {
        when(services.getNodeServicesByNodeId(resourceId)).thenReturn(List.of(
                nodeService("node_exporter", Map.of("registeredByCapabilityId", UUID.randomUUID().toString())),
                nodeService("other", Map.of("registeredByCapabilityId", capabilityId.toString()))));

        registrar.deregister(resourceId, capabilityId);

        verify(services, never()).removeServiceByName(any(), any());
    }
}
