package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.resource_management.common.resources.ResourceAccessCheckRequest;
import org.eclipse.slm.resource_management.common.resources.ResourceAccessCheckResponse;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.resource_management.service.client.ResourcesApiClient;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOfferingOrderService;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** GET .../dependency-check: the resource has to be readable by the caller */
class ServiceOfferingVersionDependencyCheckEndpointTest {

    private final OfferingDependencyChecker checker = mock(OfferingDependencyChecker.class);
    private final ResourceManagementClientFactory clientFactory = mock(ResourceManagementClientFactory.class);
    private final ResourcesApiClient resources = mock(ResourcesApiClient.class);
    private final ServiceOfferingVersionDeploymentRestController controller = new ServiceOfferingVersionDeploymentRestController(
            mock(ServiceOfferingOrderService.class), checker, clientFactory);

    private final UUID offeringId = UUID.randomUUID();
    private final UUID versionId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        var jwt = Jwt.withTokenValue("user-token").header("alg", "none").subject("user").claim("groups", List.of("g")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        var client = mock(ResourceManagementClient.class);
        when(clientFactory.createWithBearerTokenAuth("user-token")).thenReturn(client);
        when(client.resources()).thenReturn(resources);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void inaccessibleResourceIsNotFound() throws Exception {
        when(resources.checkResourceAccess(new ResourceAccessCheckRequest(List.of(resourceId))))
                .thenReturn(ResponseEntity.ok(new ResourceAccessCheckResponse(Set.of())));

        assertThatThrownBy(() -> controller.checkServiceOfferingVersionDependencies(offeringId, versionId, resourceId))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(checker, never()).check(any(), any(), any(), any());
    }

    @Test
    void accessibleResourceIsChecked() throws Exception {
        when(resources.checkResourceAccess(new ResourceAccessCheckRequest(List.of(resourceId))))
                .thenReturn(ResponseEntity.ok(new ResourceAccessCheckResponse(Set.of(resourceId))));
        when(checker.check(eq(offeringId), eq(versionId), eq(resourceId), any())).thenReturn(List.of());

        assertThat(controller.checkServiceOfferingVersionDependencies(offeringId, versionId, resourceId).getBody()).isEmpty();
    }

    @Test
    void withoutResourceNoResourceAccessIsNeeded() throws Exception {
        when(checker.check(eq(offeringId), eq(versionId), eq(null), any())).thenReturn(List.of());

        controller.checkServiceOfferingVersionDependencies(offeringId, versionId, null);

        verify(resources, never()).checkResourceAccess(any());
    }
}
