package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceTargets.ServiceInstanceTarget;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ServiceInstanceTargetsImplTest {

    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final ServiceInstanceTargetsImpl targets = new ServiceInstanceTargetsImpl(persistence);

    @Test
    void resolvesResourceAndOfferingOfTheInstance() {
        var instanceId = UUID.randomUUID();
        var resourceId = UUID.randomUUID();
        var offeringId = UUID.randomUUID();
        var versionId = UUID.randomUUID();
        var instance = new ServiceInstance(instanceId, List.of(), Map.of(), resourceId, UUID.randomUUID(), offeringId,
                versionId, List.of(), List.of());
        when(persistence.getByIdUnfiltered(instanceId)).thenReturn(Optional.of(instance));

        assertThat(targets.resolve(instanceId))
                .contains(new ServiceInstanceTarget(instanceId, resourceId, offeringId, versionId));
    }

    @Test
    void unknownInstanceResolvesToEmpty() {
        var instanceId = UUID.randomUUID();
        when(persistence.getByIdUnfiltered(instanceId)).thenReturn(Optional.empty());

        assertThat(targets.resolve(instanceId)).isEmpty();
    }

    @Test
    void nullIdResolvesToEmptyWithoutLookup() {
        assertThat(targets.resolve(null)).isEmpty();
        verifyNoInteractions(persistence);
    }
}
