package org.eclipse.slm.resource_management.common.resources;

import org.eclipse.slm.common.access.AccessControlPolicyRepository;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessLevel;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.aas.submodels.aid.InterfaceRevisions;
import org.eclipse.slm.resource_management.common.aas.ResourceAccess;
import org.eclipse.slm.resource_management.common.aas.ResourcesAasHandler;
import org.eclipse.slm.resource_management.common.aas.ResourceSubmodelValues;
import org.eclipse.slm.resource_management.common.aas.ResourcesSubmodelManager;
import org.eclipse.slm.resource_management.common.aas.submodels.SubmodelsRestController;
import org.eclipse.slm.resource_management.common.adapters.ResourcesVaultClient;
import org.eclipse.slm.resource_management.common.device_interfaces.DeviceInterface;
import org.eclipse.slm.resource_management.common.device_interfaces.DeviceInterfaceJpaRepository;
import org.eclipse.slm.resource_management.common.device_interfaces.DeviceInterfaceService;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.location.LocationJpaRepository;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.eclipse.slm.resource_management.common.resources.search.ResourceSearchDataRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** With the real rules of the access levels: who may read a resource sees all of it, but changes nothing. */
class ResourceReaderTest {

    private final UUID id = UUID.randomUUID();
    private final BasicResource resource = new BasicResource(id, "press", "192.0.2.1");
    private final AccessControlPolicyRepository policies = mock(AccessControlPolicyRepository.class);
    private final ResourceJpaRepository repository = mock(ResourceJpaRepository.class);
    private final DeviceInterfaceJpaRepository interfaces = mock(DeviceInterfaceJpaRepository.class);
    private final ResourcesSubmodelManager submodels = mock(ResourcesSubmodelManager.class);
    private final AccessControlService accessControl = new AccessControlService(policies);
    private final ResourcesManager manager = new ResourcesManagerImpl(repository, accessControl, mock(ResourcesVaultClient.class),
            Optional.empty(), mock(LocationJpaRepository.class), mock(ApplicationEventPublisher.class), mock(ResourcesAasHandler.class),
            mock(ResourceEventMessageSender.class), mock(RemoteAccessManager.class), mock(ResourceSearchDataRepository.class));
    private final InterfaceRevisions revisions = new InterfaceRevisions();
    private final ResourceAccess access = new ResourceAccess(manager, repository, accessControl, revisions);
    private final DeviceInterfaceService interfaceService =
            new DeviceInterfaceService(interfaces, repository, manager, mock(ApplicationEventPublisher.class));
    private final SubmodelsRestController submodelsApi =
            new SubmodelsRestController(manager, submodels, mock(ResourceSubmodelValues.class), 2);
    private final ResourcesRestController resourcesApi = new ResourcesRestController(manager, access, null);
    private UserContext user;
    /** Level of the user on the resource, null: none */
    private AccessLevel granted;

    @BeforeEach
    void setUp() {
        var jwt = Jwt.withTokenValue("token").header("alg", "none").subject("u").claim("groups", List.of("/users/u")).build();
        var token = new JwtAuthenticationToken(jwt);
        SecurityContextHolder.getContext().setAuthentication(token);
        user = UserContext.fromJwt(token);
        when(repository.findById(id)).thenReturn(Optional.of(resource));
        when(repository.findExistingIds(Set.of(id))).thenReturn(Set.of(id));
        when(repository.findByIdIn(Set.of(id))).thenReturn(List.of(resource));
        when(policies.countAccessGranting(any(), any(), eq(id), any()))
                .thenAnswer(i -> i.<Collection<AccessLevel>>getArgument(3).stream().anyMatch(l -> l == granted) ? 1L : 0L);
        when(policies.findAccessibleObjectIds(any(), any(), any()))
                .thenAnswer(i -> i.<Collection<AccessLevel>>getArgument(2).stream().anyMatch(l -> l == granted) ? Set.of(id) : Set.of());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aReaderSeesTheResourceItsAasAndItsSubmodels() {
        granted = AccessLevel.READ;

        assertThat(access.mayReadAas(id)).isTrue();
        assertThat(access.find(id)).contains(resource);
        assertThat(access.readableForAas(List.of(id))).containsExactly(id);
        assertThat(access.accessDetails(List.of(id))).containsExactly(new ResourceAccessDetails(id, false, "192.0.2.1", "press", revisions.of(id)));
        assertThat(interfaceService.list(id, user)).isEmpty();
        assertThat(submodelsApi.getResourceSubmodels(id).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(submodelsApi.getResourceSubmodelValues(id, null).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(resourcesApi.getOwnerGroupsOfResource(id).getStatusCode().is2xxSuccessful()).isTrue();
    }

    @Test
    void aReaderChangesNothing() {
        for (var level : List.of(AccessLevel.READ, AccessLevel.OPERATE)) {
            granted = level;
            var itf = new DeviceInterface("a", null, "tcp", null, 3000, null, null, null, null, null);
            assertThatThrownBy(() -> interfaceService.put(id, itf, user)).isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> interfaceService.replaceAll(id, List.of(itf), user)).isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> interfaceService.delete(id, "a", user)).isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> submodelsApi.addSubmodels(id, new MockMultipartFile("aasx", new byte[0])))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> submodelsApi.deleteSubmodel(id, "aWQ")).isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> resourcesApi.setConnectionParametersOfResource(id, "other")).isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> manager.setLocationOfResource(id, UUID.randomUUID(), user)).isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> manager.updateResource(id, new ResourceUpdateRequest(), user)).isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> manager.deleteResource(id, user)).isInstanceOf(RuntimeException.class);
        }
        verify(repository, never()).save(any());
        verify(repository, never()).delete(any());
        verify(repository, never()).deleteById(any());
        verifyNoInteractions(interfaces, submodels);
    }

    @Test
    void anOwnerMayChangeAndAStrangerSeesNothing() {
        granted = AccessLevel.OWNER;
        assertThat(access.accessDetails(List.of(id))).extracting(ResourceAccessDetails::changeable).containsExactly(true);

        granted = null;
        assertThat(access.mayReadAas(id)).isFalse();
        assertThat(access.readableForAas(List.of(id))).isEmpty();
        assertThat(access.accessDetails(List.of(id))).isEmpty();
        assertThatThrownBy(() -> resourcesApi.getOwnerGroupsOfResource(id)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> submodelsApi.getResourceSubmodels(id)).isInstanceOf(ResourceNotFoundException.class);
    }
}
