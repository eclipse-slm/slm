package org.eclipse.slm.resource_management.common.remote_access;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.credentials.exceptions.CredentialRuntimeException;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.credentials.ResourceCredentialsManager;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** slm#89: a failed creation must not leave a remote access behind, a missing credential must not block deletion. */
class RemoteAccessManagerImplTest {

    private final RemoteAccessJpaRepository repository = mock(RemoteAccessJpaRepository.class);
    private final AccessControlService accessControlService = mock(AccessControlService.class);
    private final ResourceCredentialsManager credentialsManager = mock(ResourceCredentialsManager.class);
    private final RemoteAccessManagerImpl manager =
            new RemoteAccessManagerImpl(repository, accessControlService, credentialsManager);

    private final UUID resourceId = UUID.randomUUID();
    private final UUID credentialId = UUID.randomUUID();

    private RemoteAccessCreateDTO createDto() {
        return new RemoteAccessCreateDTO("/users/u", credentialId, null, 22, ConnectionType.ssh);
    }

    @Test
    void unknownCredentialIsRejectedBeforeAnythingIsStored() {
        when(credentialsManager.getCredentialByIdForUser(eq(credentialId), anyString()))
                .thenThrow(new CredentialRuntimeException("not found"));

        assertThatThrownBy(() -> manager.addRemoteAccessForResource(resourceId, createDto(), "token"))
                .isInstanceOf(RemoteAccessCredentialInvalidException.class);
        verifyNoInteractions(repository, accessControlService);
    }

    private void credentialExists() {
        var credential = mock(org.eclipse.slm.resource_management.common.credentials.ResourceCredentialReadDTO.class,
                org.mockito.Mockito.RETURNS_DEEP_STUBS);
        when(credential.getData().getCredentialDataType())
                .thenReturn(org.eclipse.slm.common.credentials.model.CredentialDataType.KEY_PAIR);
        when(credential.getVaultPath()).thenReturn("group/credential");
        when(credentialsManager.getCredentialByIdForUser(eq(credentialId), anyString())).thenReturn(credential);
    }

    @Test
    void storesTheVaultPathOfTheCredential() {
        credentialExists();
        var saved = new java.util.concurrent.atomic.AtomicReference<RemoteAccessEntity>();
        when(repository.save(any(RemoteAccessEntity.class))).thenAnswer(inv -> {
            saved.set(inv.getArgument(0));
            return saved.get();
        });
        when(repository.findById(any(UUID.class))).thenAnswer(inv -> Optional.of(saved.get()));

        manager.addRemoteAccessForResource(resourceId, createDto(), "token");

        assertThat(saved.get().getCredentialPath()).isEqualTo("group/credential");
    }

    @Test
    void failedLinkingRemovesTheStoredRemoteAccess() {
        credentialExists();
        doThrow(new RuntimeException("link failed"))
                .when(credentialsManager).addEntityLinksToCredential(eq(credentialId), anyList(), anyString());

        assertThatThrownBy(() -> manager.addRemoteAccessForResource(resourceId, createDto(), "token"))
                .isInstanceOf(RemoteAccessRuntimeException.class);
        verify(repository).save(any(RemoteAccessEntity.class));
        verify(repository).deleteById(any(UUID.class));
        verify(accessControlService).removeObjectFromAllPolicies(eq(AccessControlObjectType.REMOTE_ACCESS), any(UUID.class));
    }

    @Test
    void deleteWorksWhenTheCredentialIsMissing() {
        var entity = new RemoteAccessEntity();
        entity.setResourceId(resourceId);
        entity.setCredentialId(credentialId);
        when(repository.findById(entity.getId())).thenReturn(Optional.of(entity));
        when(credentialsManager.getCredentialByIdForUser(eq(credentialId), anyString()))
                .thenThrow(new CredentialRuntimeException("not found"));

        manager.deleteRemoteAccessById(resourceId, entity.getId(), "token", false);

        verify(repository).deleteById(entity.getId());
        verify(accessControlService).removeObjectFromAllPolicies(AccessControlObjectType.REMOTE_ACCESS, entity.getId());
    }

    @Test
    void systemRoleSeesRemoteAccessesToExecuteButNotToWrite() {
        var policies = mock(org.eclipse.slm.common.access.AccessControlPolicyRepository.class);
        var realAccess = new AccessControlService(policies);
        var systemManager = new RemoteAccessManagerImpl(repository, realAccess, credentialsManager);
        var entity = new RemoteAccessEntity();
        entity.setId(UUID.randomUUID());
        entity.setCredentialId(credentialId);
        when(repository.findByResourceId(resourceId)).thenReturn(java.util.List.of(entity));
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("t").header("alg", "none")
                .claim("sub", "sa").build();
        var system = new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(jwt,
                java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_slm-system")));

        assertThat(systemManager.getRemoteAccessesOfResource(resourceId, system,
                org.eclipse.slm.common.access.AccessMode.EXECUTE)).hasSize(1);
        assertThat(systemManager.getRemoteAccessesOfResource(resourceId, system)).isEmpty();
    }
}
