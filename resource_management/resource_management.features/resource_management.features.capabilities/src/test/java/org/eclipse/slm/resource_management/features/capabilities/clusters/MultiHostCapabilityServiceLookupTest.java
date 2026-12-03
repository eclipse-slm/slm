package org.eclipse.slm.resource_management.features.capabilities.clusters;

import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

class MultiHostCapabilityServiceLookupTest {

    private static MultiHostCapabilityService service(UUID serviceId) {
        return new MultiHostCapabilityService(UUID.randomUUID(), serviceId, new DeploymentCapability(UUID.randomUUID()),
                new HashMap<>(), CapabilityServiceStatus.READY, false, new HashMap<>());
    }

    @Test
    void findsServiceByItsUuid() throws Exception {
        var factory = mock(ConsulClientFactory.class);
        when(factory.createAdminClient()).thenReturn(mock(ConsulClient.class));
        var client = spy(new MultiHostCapabilitiesConsulClient(factory, mock(CapabilityJpaRepository.class)));
        var wanted = service(UUID.randomUUID());
        doReturn(List.of(service(UUID.randomUUID()), wanted)).when(client).getMultiHostCapabilitiesServicesOfUser();

        var result = client.getMultiHostCapabilityServiceOfUser(wanted.getServiceId());

        assertTrue(result.isPresent());
        assertEquals(wanted.getServiceId(), result.get().getServiceId());
    }

    @Test
    void emptyIfNoServiceHasTheUuid() throws Exception {
        var factory = mock(ConsulClientFactory.class);
        when(factory.createAdminClient()).thenReturn(mock(ConsulClient.class));
        var client = spy(new MultiHostCapabilitiesConsulClient(factory, mock(CapabilityJpaRepository.class)));
        doReturn(List.of(service(UUID.randomUUID()))).when(client).getMultiHostCapabilitiesServicesOfUser();

        assertTrue(client.getMultiHostCapabilityServiceOfUser(UUID.randomUUID()).isEmpty());
    }
}
