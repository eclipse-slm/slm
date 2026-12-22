package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.eclipse.slm.service_management.features.change_requests.api.DeviceIdentity;
import org.eclipse.slm.service_management.features.service_deployment.api.devicewindow.DeviceProductionWindow;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DeviceProductionWindowRestControllerTest {

    private final UUID serviceInstanceId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();
    private final ProductionWindows productionWindows = mock(ProductionWindows.class);
    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final DeviceProductionWindowRestController controller =
            new DeviceProductionWindowRestController(productionWindows, persistence);

    @BeforeEach
    void setUp() {
        var serviceInstance = mock(ServiceInstance.class);
        when(serviceInstance.getResourceId()).thenReturn(resourceId);
        when(persistence.getByIdUnfiltered(serviceInstanceId)).thenReturn(Optional.of(serviceInstance));
        callAs(token(serviceInstanceId, "ROLE_slm-device"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void tellsTheDeviceTheWindowOfItsResource() throws Exception {
        var openUntil = Instant.parse("2026-12-22T18:00:00Z");
        var next = Instant.parse("2026-12-23T18:00:00Z");
        when(productionWindows.stateOf(resourceId)).thenReturn(
                new ProductionWindowState(resourceId, UUID.randomUUID(), true, "Open", openUntil, next, 60, 30));

        assertThat(controller.getProductionWindow(serviceInstanceId).getBody())
                .isEqualTo(new DeviceProductionWindow(true, true, openUntil, next));
    }

    @Test
    void tellsAClosedWindow() throws Exception {
        when(productionWindows.stateOf(resourceId)).thenReturn(
                new ProductionWindowState(resourceId, UUID.randomUUID(), false, "Closed", null, null, 60, 30));

        assertThat(controller.getProductionWindow(serviceInstanceId).getBody())
                .isEqualTo(new DeviceProductionWindow(true, false, null, null));
    }

    @Test
    void withoutAWindowTheDeviceMayAlwaysChange() throws Exception {
        when(productionWindows.stateOf(resourceId)).thenReturn(ProductionWindowState.none(resourceId));

        assertThat(controller.getProductionWindow(serviceInstanceId).getBody())
                .isEqualTo(new DeviceProductionWindow(false, true, null, null));
    }

    @Test
    void anUnknownStateIsNeverNoWindow() {
        when(productionWindows.stateOf(resourceId)).thenThrow(new ProductionWindows.UnavailableException("down"));

        assertStatus(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void onlyTheClientOfTheInstanceItselfMayAsk() {
        List<Authentication> others = List.of(
                token(UUID.randomUUID(), "ROLE_slm-device"),
                token(serviceInstanceId, "ROLE_slm-user"),
                new UsernamePasswordAuthenticationToken("api-key", null,
                        List.of(new SimpleGrantedAuthority("ROLE_slm-device"))));
        for (var caller : others) {
            callAs(caller);
            assertStatus(HttpStatus.FORBIDDEN);
        }
        callAs(null);
        assertStatus(HttpStatus.FORBIDDEN);
        verifyNoInteractions(productionWindows, persistence);
    }

    @Test
    void anInstanceThatDoesNotExistIsNotFound() {
        when(persistence.getByIdUnfiltered(serviceInstanceId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.getProductionWindow(serviceInstanceId))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
        verifyNoInteractions(productionWindows);
    }

    private void assertStatus(HttpStatus status) {
        assertThatThrownBy(() -> controller.getProductionWindow(serviceInstanceId))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }

    private static void callAs(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static JwtAuthenticationToken token(UUID instanceOfClient, String authority) {
        var jwt = Jwt.withTokenValue("token").header("alg", "none").subject("subject")
                .claim("azp", DeviceIdentity.clientId(instanceOfClient)).build();
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(authority)));
    }
}
