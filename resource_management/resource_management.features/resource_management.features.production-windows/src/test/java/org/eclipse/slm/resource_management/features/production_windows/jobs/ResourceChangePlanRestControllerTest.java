package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanOutcome;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanProvider;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanRestApi.End;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanRestApi.Start;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResourceChangePlanRestControllerTest {

    private final ResourceChangePlanProvider provider = mock(ResourceChangePlanProvider.class);
    private final ResourceChangePlanRestController controller;
    private final UUID changeRequest = UUID.randomUUID();

    ResourceChangePlanRestControllerTest() {
        when(provider.type()).thenReturn("resource-job");
        when(provider.status("1")).thenReturn(ResourceChangePlanStatus.succeeded());
        controller = new ResourceChangePlanRestController(List.of(provider));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void caller(String... roles) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString())
                .claim("realm_access", Map.of("roles", List.of(roles))).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                AuthorityUtils.createAuthorityList(java.util.Arrays.stream(roles).map(role -> "ROLE_" + role).toList())));
    }

    private static HttpStatus statusOf(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        return HttpStatus.valueOf(catchThrowableOfType(ResponseStatusException.class, call).getStatusCode().value());
    }

    @Test
    void nobodyButTheServicesMayReadOrStartPlans() {
        caller("slm-user", "slm-operator", "slm-admin");

        assertThatThrownBy(() -> controller.getResourceChangePlan("resource-job", "1"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.getResourceChangePlanStatus("resource-job", "1"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.startResourceChangePlan("resource-job", "1", new Start(changeRequest)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.endResourceChangePlan("resource-job", "1", new End(changeRequest, ResourceChangePlanOutcome.FAILED, "")))
                .isInstanceOf(AccessDeniedException.class);
        verify(provider, never()).start(any(), any());
        verify(provider, never()).end(any(), any(), any(), any());
    }

    @Test
    void servicesReachTheProviderOfTheType() {
        caller("slm-system");

        controller.startResourceChangePlan("resource-job", "1", new Start(changeRequest));
        controller.endResourceChangePlan("resource-job", "1", new End(changeRequest, ResourceChangePlanOutcome.FAILED, "revoked"));

        verify(provider).start("1", changeRequest);
        verify(provider).end("1", changeRequest, ResourceChangePlanOutcome.FAILED, "revoked");
        assertThat(controller.getResourceChangePlanStatus("resource-job", "1").getBody())
                .isEqualTo(ResourceChangePlanStatus.succeeded());
        assertThat(statusOf(() -> controller.getResourceChangePlan("resource-job", "2"))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(() -> controller.getResourceChangePlan("other", "1"))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(() -> controller.startResourceChangePlan("resource-job", "1", new Start(null))))
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
