package org.eclipse.slm.resource_management.common.remote_access;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.credentials.exceptions.CredentialRuntimeException;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.credentials.ResourceCredentialsManager;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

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

    @Test
    void failedLinkingRemovesTheStoredRemoteAccess() {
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
}
