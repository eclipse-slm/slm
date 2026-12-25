package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.jwt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ServiceInstancesRestControllerHistoryTest {

    private ServiceInstancesHandler handler;
    private ServiceInstancesRestController controller;
    private final UUID id = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        handler = mock(ServiceInstancesHandler.class);
        controller = new ServiceInstancesRestController(handler, null, mock(ServiceInstanceSecrets.class));
        SecurityContextHolder.getContext().setAuthentication(jwt());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rollbackPassesTargetAndReasonOfTheUser() throws Exception {
        var target = UUID.randomUUID();

        var response = controller.rollbackServiceInstance(id, target, "because");

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        verify(handler).rollbackServiceInstance(eq(id), eq(target), eq("because"), any());
    }

    @Test
    void historyOfUnknownOrForeignInstanceIsNotFound() throws Exception {
        when(handler.getHistoryOfServiceInstance(eq(id), any())).thenThrow(new ServiceInstanceNotFoundException(id));

        assertThatThrownBy(() -> controller.getHistoryOfServiceInstance(id))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
    }

    @Test
    void ordersAreOnlyReturnedAfterTheAccessCheck() throws Exception {
        when(handler.getOrdersOfServiceInstance(eq(id), any())).thenThrow(new ServiceInstanceNotFoundException(id));

        assertThatThrownBy(() -> controller.getOrdersOfServiceInstance(id))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
        when(handler.getOrdersOfServiceInstance(eq(id), any())).thenReturn(List.of());
        assertThat(controller.getOrdersOfServiceInstance(id).getBody()).isEmpty();
    }
}
