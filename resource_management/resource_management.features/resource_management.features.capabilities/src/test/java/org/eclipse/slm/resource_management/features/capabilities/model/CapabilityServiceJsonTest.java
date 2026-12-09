package org.eclipse.slm.resource_management.features.capabilities.model;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Capability services leave RM as JSON (e.g. in the service hosters of {@code /resources/providers}) and are read
 * again by the clients (service management) into the same classes. The constructor parameters of the subclasses
 * must bind to the JSON properties, otherwise reading fails or silently loses values.
 */
class CapabilityServiceJsonTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().findAndAddModules().build();

    private static DeploymentCapability capability() {
        var capability = new DeploymentCapability(UUID.randomUUID());
        capability.setName("K3s");
        capability.setCapabilityClass("DeploymentCapability");
        return capability;
    }

    private CapabilityService roundTrip(CapabilityService service) throws Exception {
        var json = jsonMapper.writeValueAsString(service);
        return jsonMapper.readValue(json, CapabilityService.class);
    }

    @Test
    void deviceCapabilityServiceSurvivesJsonRoundTrip() throws Exception {
        var service = new DeviceCapabilityService(UUID.randomUUID(), UUID.randomUUID(), capability(),
                CapabilityServiceStatus.READY, true, new HashMap<>(Map.of("key", "value")));

        var read = roundTrip(service);

        assertThat(read).isInstanceOf(DeviceCapabilityService.class);
        assertThat(read.getResourceId()).isEqualTo(service.getResourceId());
        assertThat(read.getServiceId()).isEqualTo(service.getServiceId());
        assertThat(read.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
        assertThat(read.getManaged()).isTrue();
        assertThat(read.getCustomMeta()).containsEntry("key", "value");
    }

    @Test
    void clusterCapabilityServiceSurvivesJsonRoundTrip() throws Exception {
        var member = UUID.randomUUID();
        var service = new ClusterCapabilityService(UUID.randomUUID(), UUID.randomUUID(), capability(),
                new HashMap<>(Map.of(member, "k3s_agent")), CapabilityServiceStatus.READY, true,
                Map.of("key", "value"));

        var read = roundTrip(service);

        assertThat(read).isInstanceOf(ClusterCapabilityService.class);
        assertThat(read.getServiceId()).isEqualTo(service.getServiceId());
        assertThat(read.getManaged()).isTrue();
        assertThat(read.getCustomMeta()).containsEntry("key", "value");
        assertThat(((ClusterCapabilityService) read).getMemberMapping()).containsEntry(member, "k3s_agent");
    }
}
