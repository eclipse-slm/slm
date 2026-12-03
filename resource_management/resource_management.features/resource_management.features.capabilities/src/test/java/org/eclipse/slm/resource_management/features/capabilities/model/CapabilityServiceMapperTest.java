package org.eclipse.slm.resource_management.features.capabilities.model;

import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The DTO id is the id of the capability service. It used to come implicitly from Consul's NodeService.id; without
 * that base class it must be mapped from {@link CapabilityService#getServiceId()} explicitly.
 */
class CapabilityServiceMapperTest {

    private static DeploymentCapability capability() {
        var capability = new DeploymentCapability(UUID.randomUUID());
        capability.setName("Docker");
        capability.setCapabilityClass("DeploymentCapability");
        return capability;
    }

    @Test
    void singleHostServiceIsMappedWithItsServiceId() {
        var capability = capability();
        var service = new SingleHostCapabilityService(UUID.randomUUID(), UUID.randomUUID(), capability,
                CapabilityServiceStatus.READY, false, new HashMap<>());

        var dto = CapabilityServiceMapper.INSTANCE.toDto(service);

        assertThat(dto.getId()).isEqualTo(service.getServiceId());
        assertThat(dto.getCapabilityId()).isEqualTo(capability.getId());
        assertThat(dto.getCapabilityClass()).isEqualTo("DeploymentCapability");
        assertThat(dto.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
    }

    @Test
    void multiHostServiceIsMappedWithItsServiceId() {
        var service = new MultiHostCapabilityService(UUID.randomUUID(), UUID.randomUUID(), capability(),
                new HashMap<>(), CapabilityServiceStatus.INSTALL, true, new HashMap<>());

        var dtos = CapabilityServiceMapper.INSTANCE.toDtoList(List.of(service));

        assertThat(dtos).singleElement().satisfies(dto -> assertThat(dto.getId()).isEqualTo(service.getServiceId()));
    }
}
