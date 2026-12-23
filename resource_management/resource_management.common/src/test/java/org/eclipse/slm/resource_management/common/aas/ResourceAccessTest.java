package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.aas.submodels.aid.InterfaceRevisions;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceAccessDetails;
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
import java.util.Set;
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

    private final AccessControlService accessControlService = mock(AccessControlService.class);

    private final InterfaceRevisions revisions = new InterfaceRevisions();

    private final ResourceAccess resourceAccess =
            new ResourceAccess(resourcesManager, resourceJpaRepository, accessControlService, revisions);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticate(String... roles) {
        var jwt = Jwt.withTokenValue("token").header("alg", "none").claim("groups", List.of(OWNER_GROUP)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                java.util.Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
    }

    @Test
    void accessCheckReturnsTheExistingResourcesTheCallersGroupsMayAccess() {
        var mine = UUID.randomUUID();
        var foreign = UUID.randomUUID();
        var unknown = UUID.randomUUID();
        when(resourceJpaRepository.findExistingIds(Set.of(mine, foreign, unknown))).thenReturn(Set.of(mine, foreign));
        when(accessControlService.getAccessibleObjectIds(any(), eq(AccessControlObjectType.RESOURCE), eq(AccessMode.READ)))
                .thenReturn(Optional.of(Set.of(mine, unknown)));
        authenticate();

        assertThat(resourceAccess.readableForAas(List.of(mine, foreign, unknown))).containsExactly(mine);

        var userContext = ArgumentCaptor.forClass(UserContext.class);
        verify(accessControlService).getAccessibleObjectIds(userContext.capture(), eq(AccessControlObjectType.RESOURCE), eq(AccessMode.READ));
        assertThat(userContext.getValue().getGroups()).contains(OWNER_GROUP);
    }

    @Test
    void accessCheckOfAnAdminAndOfTheReaderRoleReturnsAllExistingResources() {
        var existing = UUID.randomUUID();
        var unknown = UUID.randomUUID();
        when(resourceJpaRepository.findExistingIds(Set.of(existing, unknown))).thenReturn(Set.of(existing));
        when(accessControlService.getAccessibleObjectIds(any(), any(), any())).thenReturn(Optional.empty());
        authenticate();
        assertThat(resourceAccess.readableForAas(List.of(existing, unknown))).containsExactly(existing);

        authenticate(ResourceAccess.ROLE_RESOURCE_READER);
        assertThat(resourceAccess.readableForAas(List.of(existing, unknown))).containsExactly(existing);
        verify(accessControlService, org.mockito.Mockito.times(1)).getAccessibleObjectIds(any(), any(), any());
    }

    private static BasicResource resource(UUID id, String ip) {
        var resource = mock(BasicResource.class);
        when(resource.getId()).thenReturn(id);
        when(resource.getIp()).thenReturn(ip);
        when(resource.getHostname()).thenReturn("host-" + ip);
        return resource;
    }

    @Test
    void theDetailsTellReadingAndChangingApart() {
        var mine = UUID.randomUUID();
        var shared = UUID.randomUUID();
        var foreign = UUID.randomUUID();
        var resources = List.of(resource(mine, "192.0.2.1"), resource(shared, "192.0.2.2"));
        when(resourceJpaRepository.findByIdIn(Set.of(mine, shared))).thenReturn(resources);
        when(resourceJpaRepository.findExistingIds(Set.of(mine, shared, foreign))).thenReturn(Set.of(mine, shared, foreign));
        when(accessControlService.getAccessibleObjectIds(any(), eq(AccessControlObjectType.RESOURCE), eq(AccessMode.READ)))
                .thenReturn(Optional.of(Set.of(mine, shared)));
        when(accessControlService.getAccessibleObjectIds(any(), eq(AccessControlObjectType.RESOURCE), eq(AccessMode.WRITE)))
                .thenReturn(Optional.of(Set.of(mine)));
        authenticate();

        assertThat(resourceAccess.accessDetails(List.of(mine, shared, foreign))).containsExactlyInAnyOrder(
                new ResourceAccessDetails(mine, true, "192.0.2.1", "host-192.0.2.1", revisions.of(mine)),
                new ResourceAccessDetails(shared, false, "192.0.2.2", "host-192.0.2.2", revisions.of(shared)));
    }

    @Test
    void whoMayReadAllResourcesMayNotChangeThem() {
        var existing = UUID.randomUUID();
        var resources = List.of(resource(existing, "192.0.2.1"));
        when(resourceJpaRepository.findByIdIn(Set.of(existing))).thenReturn(resources);
        when(resourceJpaRepository.findExistingIds(Set.of(existing))).thenReturn(Set.of(existing));
        // the real rules: the system role bypasses the policies for reading, not for changing
        var policies = mock(org.eclipse.slm.common.access.AccessControlPolicyRepository.class);
        var access = new ResourceAccess(resourcesManager, resourceJpaRepository, new AccessControlService(policies), revisions);
        for (var role : List.of("slm-system", ResourceAccess.ROLE_RESOURCE_READER)) {
            authenticate(role);
            assertThat(access.accessDetails(List.of(existing))).as(role)
                    .containsExactly(new ResourceAccessDetails(existing, false, "192.0.2.1", "host-192.0.2.1", revisions.of(existing)));
        }
        authenticate("slm-admin");
        assertThat(access.accessDetails(List.of(existing))).extracting(ResourceAccessDetails::changeable).containsExactly(true);
        authenticate();
        assertThat(access.accessDetails(List.of(existing))).isEmpty();
    }

    @Test
    void theDetailsWithoutCallerAreEmpty() {
        assertThat(resourceAccess.accessDetails(List.of(UUID.randomUUID()))).isEmpty();
        verifyNoInteractions(resourceJpaRepository, accessControlService);
    }

    @Test
    void readableAnswersForClustersTheCallerHasAccessTo() {
        var resource = UUID.randomUUID();
        var cluster = UUID.randomUUID();
        var foreignCluster = UUID.randomUUID();
        when(resourceJpaRepository.findExistingIds(Set.of(resource, cluster, foreignCluster))).thenReturn(Set.of(resource));
        when(accessControlService.getAccessibleObjectIds(any(), any(), any())).thenReturn(Optional.of(Set.of(resource)));
        when(accessControlService.hasAccess(eq(AccessControlObjectType.CAPABILITY_SERVICE), eq(cluster), any()))
                .thenReturn(true);
        authenticate();

        var ids = List.of(resource, cluster, foreignCluster);
        assertThat(resourceAccess.readable(ids)).containsExactlyInAnyOrder(resource, cluster);
        assertThat(resourceAccess.readableForAas(ids)).containsExactly(resource);
        SecurityContextHolder.clearContext();
        assertThat(resourceAccess.readable(ids)).isEmpty();
    }

    @Test
    void accessCheckWithoutCallerOrIdsReturnsNothing() {
        assertThat(resourceAccess.readableForAas(List.of(UUID.randomUUID()))).isEmpty();
        authenticate();
        assertThat(resourceAccess.readableForAas(List.of())).isEmpty();
        verifyNoInteractions(resourceJpaRepository, accessControlService);
    }

    @Test
    void looksUpTheResourceWithTheGroupsOfTheCaller() throws Exception {
        var resourceId = UUID.randomUUID();
        var resource = mock(BasicResource.class);
        when(resourcesManager.getResourceById(eq(resourceId), any(), eq(AccessMode.READ))).thenReturn(Optional.of(resource));
        var jwt = Jwt.withTokenValue("caller-token")
                .header("alg", "none")
                .claim("groups", List.of(OWNER_GROUP))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        assertThat(resourceAccess.find(resourceId)).contains(resource);

        var userContext = ArgumentCaptor.forClass(UserContext.class);
        verify(resourcesManager).getResourceById(eq(resourceId), userContext.capture(), eq(AccessMode.READ));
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
        when(resourcesManager.getResourceById(eq(resourceId), any(), eq(AccessMode.READ))).thenReturn(Optional.empty());

        assertThat(resourceAccess.mayReadAas(resourceId)).isFalse();
    }

    @Test
    void findsNothingWithoutAuthenticatedCaller() {
        assertThat(resourceAccess.find(UUID.randomUUID())).isEmpty();

        assertThat(resourceAccess.mayReadAas(UUID.randomUUID())).isFalse();
        verifyNoInteractions(resourcesManager);
    }
}
