package org.eclipse.slm.resource_management.common.resources;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.aas.ResourcesAasHandler;
import org.eclipse.slm.resource_management.common.aas.submodels.digitalnameplate.DigitalNameplateV3;
import org.eclipse.slm.resource_management.common.adapters.ResourcesVaultClient;
import org.eclipse.slm.resource_management.common.exceptions.ResourceDefinitionException;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.location.LocationJpaRepository;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.eclipse.slm.resource_management.common.ports.ICapabilitiesManager;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.never;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ResourcesManagerImplTest {

    private ResourceJpaRepository resourceJpaRepository;
    private AccessControlService accessControlService;
    private ResourcesVaultClient resourcesVaultClient;
    private ResourcesAasHandler resourcesAasHandler;
    private ResourceEventMessageSender resourceEventMessageSender;
    private RemoteAccessManager remoteAccessManager;
    private ResourcesManagerImpl resourcesManager;
    private ICapabilitiesManager capabilitiesManager;

    @BeforeEach
    void setUp() {
        resourceJpaRepository = mock(ResourceJpaRepository.class);
        accessControlService = mock(AccessControlService.class);
        resourcesVaultClient = mock(ResourcesVaultClient.class);
        resourcesAasHandler = mock(ResourcesAasHandler.class);
        resourceEventMessageSender = mock(ResourceEventMessageSender.class);
        remoteAccessManager = mock(RemoteAccessManager.class);
        capabilitiesManager = mock(ICapabilitiesManager.class);
        when(resourceJpaRepository.save(any(BasicResource.class))).thenAnswer(inv -> inv.getArgument(0));
        when(resourcesVaultClient.ownerGroupHasVaultGroup(any())).thenReturn(true);

        resourcesManager = new ResourcesManagerImpl(resourceJpaRepository, accessControlService, resourcesVaultClient,
                Optional.of(capabilitiesManager), mock(LocationJpaRepository.class), mock(ApplicationEventPublisher.class),
                resourcesAasHandler, resourceEventMessageSender, remoteAccessManager,
                mock(org.eclipse.slm.resource_management.common.resources.search.ResourceSearchDataRepository.class));
    }

    private BasicResource createResource(String hostname, String ip, DigitalNameplateV3 digitalNameplateV3,
                                         String fullPathOwnerGroupId) throws Exception {
        return resourcesManager.createResource(UUID.randomUUID(), null, hostname, ip, null, null,
                digitalNameplateV3, fullPathOwnerGroupId);
    }

    @Nested
    class CreateResource {

        @Test
        void validResourceIsCreated() throws Exception {
            when(resourcesVaultClient.createVaultPath(any(), any())).thenAnswer(inv -> "group/devices/" + inv.getArgument(0));

            var resource = createResource("host", "10.0.0.1", new DigitalNameplateV3(), "/users/u");

            assertThat(resource.getVaultPath()).isEqualTo("group/devices/" + resource.getId());

            assertThat(resource.getHostname()).isEqualTo("host");
            verify(resourceJpaRepository).save(any(BasicResource.class));
            verify(resourcesAasHandler).createResourceAasAndSubmodels(any(), any());
        }

        @Test
        void missingDigitalNameplateIsRejectedAsDefinitionError() {
            assertThatThrownBy(() -> createResource("host", "10.0.0.1", null, "/users/u"))
                    .isInstanceOf(ResourceDefinitionException.class)
                    .hasMessageContaining("digitalNameplateV3");
            assertNothingCreated();
        }

        @Test
        void blankHostnameIsRejectedAsDefinitionError() {
            assertThatThrownBy(() -> createResource(" ", "10.0.0.1", new DigitalNameplateV3(), "/users/u"))
                    .isInstanceOf(ResourceDefinitionException.class)
                    .hasMessageContaining("hostname");
            assertNothingCreated();
        }

        @Test
        void missingIpIsRejectedAsDefinitionError() {
            assertThatThrownBy(() -> createResource("host", null, new DigitalNameplateV3(), "/users/u"))
                    .isInstanceOf(ResourceDefinitionException.class)
                    .hasMessageContaining("IP");
            assertNothingCreated();
        }

        @Test
        void missingOwnerGroupIsRejectedAsDefinitionError() {
            assertThatThrownBy(() -> createResource("host", "10.0.0.1", new DigitalNameplateV3(), ""))
                    .isInstanceOf(ResourceDefinitionException.class)
                    .hasMessageContaining("fullPathOwnerGroupId");
            assertNothingCreated();
        }

        @Test
        void ownerGroupWithoutVaultGroupIsRejectedWith422BeforeAnythingIsStored() {
            when(resourcesVaultClient.ownerGroupHasVaultGroup("/userGroups/unknown")).thenReturn(false);

            assertThatThrownBy(() -> createResource("host", "10.0.0.1", new DigitalNameplateV3(), "/userGroups/unknown"))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("/userGroups/unknown")
                    .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                            .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
            verifyNoInteractions(resourceJpaRepository, accessControlService, resourcesAasHandler,
                    resourceEventMessageSender);
            verify(resourcesVaultClient, never()).createVaultPath(any(), any());
        }

        private void assertNothingCreated() {
            verifyNoInteractions(resourceJpaRepository, accessControlService, resourcesVaultClient,
                    resourcesAasHandler, resourceEventMessageSender);
        }
    }

    @Nested
    class RemoteAccessIdsOfResource {

        private final UUID resourceId = UUID.randomUUID();
        private final UUID visibleRemoteAccess = UUID.randomUUID();
        private final UUID hiddenRemoteAccess = UUID.randomUUID();

        @BeforeEach
        void setUp() {
            when(accessControlService.hasAccess(eq(AccessControlObjectType.RESOURCE), eq(resourceId), any()))
                    .thenReturn(true);
            when(resourceJpaRepository.findById(resourceId))
                    .thenReturn(Optional.of(new BasicResource(resourceId, "host", "10.0.0.1")));
            when(remoteAccessManager.getRemoteAccessIdsOfResource(resourceId))
                    .thenReturn(List.of(visibleRemoteAccess, hiddenRemoteAccess));
        }

        @Test
        void userSeesOnlyAccessibleRemoteAccesses() {
            var user = new UserContext(Set.of("/users/u"), false);
            when(accessControlService.getAccessibleObjectIds(user, AccessControlObjectType.REMOTE_ACCESS))
                    .thenReturn(Optional.of(Set.of(visibleRemoteAccess)));

            var resource = resourcesManager.getResourceByIdOrThrow(resourceId, user);

            assertThat(resource.getRemoteAccessIds()).containsExactly(visibleRemoteAccess);
        }

        @Test
        void adminSeesAllRemoteAccesses() {
            var admin = new UserContext(Set.of(), true);
            when(accessControlService.getAccessibleObjectIds(admin, AccessControlObjectType.REMOTE_ACCESS))
                    .thenReturn(Optional.empty());

            var resource = resourcesManager.getResourceByIdOrThrow(resourceId, admin);

            assertThat(resource.getRemoteAccessIds()).containsExactly(visibleRemoteAccess, hiddenRemoteAccess);
        }
    }

    @Nested
    class DeleteResource {

        private final UUID resourceId = UUID.randomUUID();
        private final UserContext user = new UserContext(Set.of("/users/u"), false);

        @BeforeEach
        void setUp() {
            when(accessControlService.hasAccess(eq(AccessControlObjectType.RESOURCE), eq(resourceId), any()))
                    .thenReturn(true);
            when(resourceJpaRepository.findById(resourceId))
                    .thenReturn(Optional.of(new BasicResource(resourceId, "host", "10.0.0.1")));
        }

        @Test
        void clusterMemberCannotBeDeleted() {
            when(capabilitiesManager.isResourceClusterMember(resourceId)).thenReturn(true);

            assertThatThrownBy(() -> resourcesManager.deleteResource(resourceId, user))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
            verify(resourceJpaRepository, never()).deleteById(any());
            verifyNoInteractions(resourcesVaultClient, resourceEventMessageSender);
        }

        @Test
        void resourceThatIsNoClusterMemberIsDeleted() {
            when(capabilitiesManager.isResourceClusterMember(resourceId)).thenReturn(false);

            resourcesManager.deleteResource(resourceId, user);

            verify(resourceJpaRepository).deleteById(resourceId);
        }
    }

    @Nested
    class SystemRole {

        private final UUID resourceId = UUID.randomUUID();
        private final UserContext system = new UserContext(Set.of(), false, "", true);
        private ResourcesManagerImpl realAccessManager;

        @BeforeEach
        void setUpRealAccessControl() {
            var realAccess = new AccessControlService(mock(org.eclipse.slm.common.access.AccessControlPolicyRepository.class));
            realAccessManager = new ResourcesManagerImpl(resourceJpaRepository, realAccess, resourcesVaultClient,
                    Optional.empty(), mock(LocationJpaRepository.class), mock(ApplicationEventPublisher.class),
                    resourcesAasHandler, resourceEventMessageSender, remoteAccessManager,
                mock(org.eclipse.slm.resource_management.common.resources.search.ResourceSearchDataRepository.class));
            var resource = new BasicResource();
            resource.setId(resourceId);
            when(resourceJpaRepository.findById(resourceId)).thenReturn(Optional.of(resource));
        }

        @Test
        void mayExecuteOnAResource() {
            assertThat(realAccessManager.getResourceById(resourceId, system,
                    org.eclipse.slm.common.access.AccessMode.EXECUTE)).isPresent();
        }

        @Test
        void mayNotUseTheDefaultAccessOrDelete() {
            assertThat(realAccessManager.getResourceById(resourceId, system)).isEmpty();
            assertThatThrownBy(() -> realAccessManager.deleteResource(resourceId, system))
                    .hasRootCauseInstanceOf(ResourceNotFoundException.class);
            verify(resourceJpaRepository, never()).delete(any(BasicResource.class));
            verify(resourceJpaRepository, never()).deleteById(any());
        }
    }
}
