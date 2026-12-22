package org.eclipse.slm.resource_management.features.capabilities.providers;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessLevel;
import org.eclipse.slm.common.access.AccessControlPolicyRepository;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The service hosters are the targets a caller may deploy to, so only those with access may be returned. */
class ServiceHosterAccessTest {

    private static final Set<String> USER = Set.of("/users/user-1");

    private final AccessControlPolicyRepository policies = mock(AccessControlPolicyRepository.class);
    private final ServiceHosterHandler handler = mock(ServiceHosterHandler.class);
    private final ProvidersRestController controller =
            new ProvidersRestController(handler, new AccessControlService(policies));
    private final ServiceHoster ofOwnResource = hoster();
    private final ServiceHoster shared = hoster();
    private final ServiceHoster foreign = hoster();

    @BeforeEach
    void setUp() {
        when(handler.getServiceHosters(any())).thenReturn(List.of(ofOwnResource, shared, foreign));
        granted(AccessControlObjectType.RESOURCE, ofOwnResource.getCapabilityService().getResourceId());
        granted(AccessControlObjectType.CAPABILITY_SERVICE, shared.getCapabilityService().getServiceId());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static ServiceHoster hoster() {
        var service = mock(CapabilityService.class);
        when(service.getServiceId()).thenReturn(UUID.randomUUID());
        when(service.getResourceId()).thenReturn(UUID.randomUUID());
        return new ServiceHoster(service);
    }

    /** Level OPERATE is enough: a deployment is a job on the resource, it does not change the resource itself. */
    private void granted(String objectType, UUID objectId) {
        when(policies.countAccessGranting(eq(USER), eq(objectType), eq(objectId),
                org.mockito.ArgumentMatchers.argThat(levels -> levels != null && levels.contains(AccessLevel.OPERATE))))
                .thenReturn(1L);
    }

    private static void caller(String... authorities) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("user-1").claim("groups", List.of()).build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(authorities)));
    }

    @Test
    void userGetsOnlyHostersOfAccessibleResourcesAndCapabilityServices() {
        caller("ROLE_slm-user", "ROLE_slm-operator");

        assertThat(controller.getServiceHosters(new ServiceHosterFilter.Builder().build())).containsExactly(ofOwnResource, shared);
    }

    @Test
    void adminsAndTheServicesOfTheSlmGetAll() {
        caller("ROLE_slm-user", "ROLE_slm-admin");
        assertThat(controller.getServiceHosters(null)).hasSize(3);

        caller("ROLE_slm-user", "ROLE_slm-system");
        assertThat(controller.getServiceHosters(null)).hasSize(3);
    }
}
