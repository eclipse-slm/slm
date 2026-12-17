package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServiceOrderVersionUsageTest {

    @Test
    void versionIsInUseOnlyWithSuccessfulOrder() {
        var repository = mock(ServiceOrderJpaRepository.class);
        var used = UUID.randomUUID();
        when(repository.existsByServiceOfferingVersionIdAndServiceOrderResult(used, ServiceOrderResult.SUCCESSFULL))
                .thenReturn(true);
        var usage = new ServiceOrderVersionUsage(repository);

        assertThat(usage.isInUse(used)).isTrue();
        assertThat(usage.isInUse(UUID.randomUUID())).isFalse();
    }
}
