package org.eclipse.slm.resource_management.common.location;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** Everybody reads locations, only administrators manage them. */
@SpringJUnitConfig(LocationRestControllerSecurityTest.MethodSecurityConfig.class)
class LocationRestControllerSecurityTest {

    @Configuration
    @EnableMethodSecurity(proxyTargetClass = true)
    @Import(LocationRestController.class)
    static class MethodSecurityConfig {
    }

    @Autowired
    LocationRestController controller;

    @MockitoBean
    LocationHandler locationHandler;

    private final UUID id = UUID.randomUUID();

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticateWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user", null, authorities));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_slm-user", "ROLE_slm-operator", "ROLE_slm-approver", "API_KEY"})
    void othersCannotManageLocations(String authority) {
        authenticateWith("ROLE_slm-user", authority);

        assertThatThrownBy(() -> controller.addLocation("Hall", null, null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.addLocation(id, "Hall", null, null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.deleteLocation(id)).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(locationHandler);
    }

    @Test
    void usersReadLocations() throws Exception {
        authenticateWith("ROLE_slm-user");

        assertThat(controller.getLocations(Optional.empty())).isEmpty();

        verify(locationHandler).getLocations();
    }

    @Test
    void administratorsManageLocations() {
        authenticateWith("ROLE_slm-admin");

        controller.addLocation("Hall", null, null);
        controller.addLocation(id, "Hall", null, null);
        controller.deleteLocation(id);

        verify(locationHandler).addLocation(any());
        verify(locationHandler).addOrUpdateLocation(eq(id), eq("Hall"), any(), any());
        verify(locationHandler).deleteLocation(id);
    }
}
