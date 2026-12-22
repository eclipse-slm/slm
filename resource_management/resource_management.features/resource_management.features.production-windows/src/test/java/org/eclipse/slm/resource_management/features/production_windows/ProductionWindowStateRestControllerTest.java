package org.eclipse.slm.resource_management.features.production_windows;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProductionWindowStateRestControllerTest {

    private final ProductionWindowAssignmentJpaRepository assignments = mock(ProductionWindowAssignmentJpaRepository.class);
    private final ProductionWindowProfileJpaRepository profiles = mock(ProductionWindowProfileJpaRepository.class);
    private final ProductionWindowEvaluator evaluator = mock(ProductionWindowEvaluator.class);
    private final AccessControlService access = mock(AccessControlService.class);
    private final UUID resourceId = UUID.randomUUID();
    private final ProductionWindowProfile profile = new ProductionWindowProfile(UUID.randomUUID());
    private final Instant next = Instant.parse("2026-12-24T22:00:00Z");
    private ProductionWindowStateRestController controller;

    @BeforeEach
    void setUp() {
        controller = new ProductionWindowStateRestController(new ProductionWindows(assignments, profiles,
                evaluator), access);
        profile.setTimeoutMinutes(90);
        when(profiles.findById(profile.getId())).thenReturn(Optional.of(profile));
        when(evaluator.evaluate(resourceId, profile)).thenReturn(ProductionWindowEvaluator.Evaluation.closed("closed", next));
        when(access.hasAccess(any(), eq(resourceId), any(), eq(AccessMode.READ))).thenReturn(true);
        caller("slm-user");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void caller(String role) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("realm_access", Map.of("roles", List.of(role))).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void stateOfTheAssignedWindowCarriesWhatAWaitingJobNeeds() {
        when(assignments.findById(resourceId))
                .thenReturn(Optional.of(new ProductionWindowAssignment(resourceId, profile.getId())));

        var state = controller.getProductionWindowState(resourceId, null).getBody();

        assertThat(state.open()).isFalse();
        assertThat(state.profileId()).isEqualTo(profile.getId());
        assertThat(state.nextWindowStart()).isEqualTo(next);
        assertThat(state.timeoutMinutes()).isEqualTo(90);
        assertThat(state.pollIntervalSeconds()).isEqualTo(profile.getPollIntervalSeconds());
    }

    @Test
    void resourceWithoutWindowIsOpenWithoutProfile() {
        var state = controller.getProductionWindowState(resourceId, null).getBody();

        assertThat(state.hasWindow()).isFalse();
        assertThat(state.open()).isTrue();
    }

    @Test
    void inaccessibleResourceIsNotFoundInsteadOfWithoutWindow() {
        when(access.hasAccess(any(), eq(resourceId), any(), eq(AccessMode.READ))).thenReturn(false);

        assertThatThrownBy(() -> controller.getProductionWindowState(resourceId, null))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(evaluator);
    }

    @Test
    void waitingJobKeepsItsProfileWhenTheAssignmentIsGone() {
        caller("slm-system");

        assertThat(controller.getProductionWindowState(resourceId, profile.getId()).getBody().open()).isFalse();
        // a deleted profile is not "no window"
        assertThatThrownBy(() -> controller.getProductionWindowState(resourceId, UUID.randomUUID()))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("410");
    }

    @Test
    void usersCannotEvaluateAnotherProfile() {
        assertThatThrownBy(() -> controller.getProductionWindowState(resourceId, profile.getId()))
                .isInstanceOf(AccessDeniedException.class);
    }
}
