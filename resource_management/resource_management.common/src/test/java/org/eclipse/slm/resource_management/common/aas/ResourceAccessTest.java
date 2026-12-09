package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The AAS endpoint of the resources serves a resource only to callers who may see it: the lookup runs with the
 * caller's token, not with the service account of the Resource Management (which owns no resources).
 */
class ResourceAccessTest {

    private static final String OWNER_GROUP = "/users/0c8fbd4b-6ad7-4a87-8e3a-1a3f4d0c2b11";

    private final ResourcesManager resourcesManager = mock(ResourcesManager.class);

    private final ResourceJpaRepository resourceJpaRepository = mock(ResourceJpaRepository.class);

    private final ResourceAccess resourceAccess = new ResourceAccess(resourcesManager, resourceJpaRepository);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void looksUpTheResourceWithTheGroupsOfTheCaller() throws Exception {
        var resourceId = UUID.randomUUID();
        var resource = mock(BasicResource.class);
        when(resourcesManager.getResourceById(eq(resourceId), any())).thenReturn(Optional.of(resource));
        var jwt = Jwt.withTokenValue("caller-token")
                .header("alg", "none")
                .claim("groups", List.of(OWNER_GROUP))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        assertThat(resourceAccess.find(resourceId)).contains(resource);

        var userContext = ArgumentCaptor.forClass(UserContext.class);
        verify(resourcesManager).getResourceById(eq(resourceId), userContext.capture());
        assertThat(userContext.getValue().getGroups()).contains(OWNER_GROUP);
    }

    @Test
    void theReaderRoleMayReadTheAasOfEveryExistingResourceButNotFindIt() throws Exception {
        var resourceId = UUID.randomUUID();
        when(resourceJpaRepository.existsById(resourceId)).thenReturn(true);
        var jwt = Jwt.withTokenValue("sa-token").header("alg", "none").claim("sub", "service-account-prometheus-aas").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority("ROLE_" + ResourceAccess.ROLE_RESOURCE_READER))));

        assertThat(resourceAccess.mayReadAas(resourceId)).isTrue();
        assertThat(resourceAccess.mayReadAas(UUID.randomUUID())).isFalse();
        verifyNoInteractions(resourcesManager);
        // the role is only for mayReadAas: find (DeviceInfo, REST semantics) still checks the groups
        assertThat(resourceAccess.find(resourceId)).isEmpty();
    }

    @Test
    void withoutTheReaderRoleTheCallerMustSeeTheResource() throws Exception {
        var resourceId = UUID.randomUUID();
        when(resourceJpaRepository.existsById(resourceId)).thenReturn(true);
        var jwt = Jwt.withTokenValue("user-token").header("alg", "none").claim("groups", List.of(OWNER_GROUP)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        when(resourcesManager.getResourceById(eq(resourceId), any())).thenReturn(Optional.empty());

        assertThat(resourceAccess.mayReadAas(resourceId)).isFalse();
    }

    @Test
    void findsNothingWithoutAuthenticatedCaller() {
        assertThat(resourceAccess.find(UUID.randomUUID())).isEmpty();

        assertThat(resourceAccess.mayReadAas(UUID.randomUUID())).isFalse();
        verifyNoInteractions(resourcesManager);
    }
}
