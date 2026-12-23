package org.eclipse.slm.resource_management.common.remote_access;

import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.common.credentials.model.CredentialDataType;
import org.eclipse.slm.common.credentials.model.CredentialDataUsernamePasswordReadDTO;
import org.eclipse.slm.common.credentials.model.CredentialEntityLinkCreateDTO;
import org.eclipse.slm.common.credentials.exceptions.CredentialRuntimeException;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.credentials.ResourceCredentialEntityType;
import org.eclipse.slm.resource_management.common.credentials.ResourceCredentialScope;
import org.eclipse.slm.resource_management.common.credentials.ResourceCredentialsManager;
import org.eclipse.slm.resource_management.common.resources.ResourceUpdatedListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class RemoteAccessManagerImpl implements RemoteAccessManager {

    private static final String POLICY_PREFIX = "remote-access_";

    private final static Logger LOG = LoggerFactory.getLogger(RemoteAccessManagerImpl.class);

    private final RemoteAccessJpaRepository remoteAccessJpaRepository;
    private final AccessControlService accessControlService;
    private final ResourceCredentialsManager resourceCredentialsManager;
    private final List<ResourceUpdatedListener> resourceUpdatedListeners = new ArrayList<>();
    private ApplicationEventPublisher eventPublisher;

    public RemoteAccessManagerImpl(
            RemoteAccessJpaRepository remoteAccessJpaRepository,
            AccessControlService accessControlService,
            ResourceCredentialsManager resourceCredentialsManager) {
        this.remoteAccessJpaRepository = remoteAccessJpaRepository;
        this.accessControlService = accessControlService;
        this.resourceCredentialsManager = resourceCredentialsManager;
    }

    /** Optional: without a publisher (e.g. in unit tests) no {@link RemoteAccessAddedEvent} is published. */
    @Autowired(required = false)
    public void setEventPublisher(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Override
    public List<RemoteAccessDTOReadMinimal> getRemoteAccessesOfResource(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken) {
        return this.getRemoteAccessesOfResource(resourceId, jwtAuthenticationToken, AccessMode.WRITE);
    }

    @Override
    public List<RemoteAccessDTOReadMinimal> getRemoteAccessesOfResource(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken, AccessMode mode) {
        var userContext = DelayedJobToken.accessOf(jwtAuthenticationToken);
        var accessibleIds = mode == AccessMode.WRITE
                ? accessControlService.getAccessibleObjectIds(userContext, AccessControlObjectType.REMOTE_ACCESS)
                : accessControlService.getAccessibleObjectIds(userContext, AccessControlObjectType.REMOTE_ACCESS, mode);
        var entities = remoteAccessJpaRepository.findByResourceId(resourceId);
        return entities.stream()
                .filter(e -> accessibleIds.isEmpty() || accessibleIds.get().contains(e.getId()))
                .map(this::toMinimalDto)
                .collect(Collectors.toList());
    }

    @Override
    public List<UUID> getRemoteAccessIdsOfResource(UUID resourceId) {
        return remoteAccessJpaRepository.findByResourceId(resourceId).stream()
                .map(RemoteAccessEntity::getId)
                .collect(Collectors.toList());
    }

    @Override
    public java.util.Map<UUID, List<UUID>> getRemoteAccessIdsOfResources(java.util.Collection<UUID> resourceIds) {
        return remoteAccessJpaRepository.findByResourceIdIn(resourceIds).stream()
                .collect(Collectors.groupingBy(RemoteAccessEntity::getResourceId,
                        Collectors.mapping(RemoteAccessEntity::getId, Collectors.toList())));
    }

    @Override
    public List<UUID> getRemoteAccessIdsOfResource(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken) {
        return getRemoteAccessesOfResource(resourceId, jwtAuthenticationToken).stream()
                .map(RemoteAccessDTOReadMinimal::getId)
                .collect(Collectors.toList());
    }

    @Override
    public RemoteAccessDTOReadFull getRemoteAccessByIdOrThrow(UUID resourceId, UUID remoteAccessId, String jwtAccessToken)
            throws RemoteAccessRuntimeException {
        try {
            // The remote access has to belong to the resource of the request path
            var entity = remoteAccessJpaRepository.findById(remoteAccessId)
                    .filter(e -> resourceId == null || resourceId.equals(e.getResourceId()))
                    .orElseThrow(() -> new RemoteAccessNotFoundException(remoteAccessId, resourceId));

            var credential = resourceCredentialsManager.getCredentialByIdForUser(entity.getCredentialId(), jwtAccessToken);
            var username = entity.getUsername() != null ? entity.getUsername() : "";
            if (credential.getData().getCredentialDataType().equals(CredentialDataType.USERNAME_PASSWORD)) {
                username = ((CredentialDataUsernamePasswordReadDTO) credential.getData()).getUsername();
            }

            return new RemoteAccessDTOReadFull(
                    entity.getId(),
                    credential,
                    username,
                    entity.getConnectionPort(),
                    entity.getConnectionType()
            );
        } catch (RemoteAccessNotFoundException e) {
            throw e;
        } catch (Exception e) {
            throw new RemoteAccessRuntimeException(
                    "Error while retrieving remote access service '" + remoteAccessId + "': " + e.getMessage(), e);
        }
    }

    @Override
    public void deleteRemoteAccessById(UUID resourceId, UUID remoteAccessId, String jwtAccessToken,
                                       boolean deleteCredentialIfOrphaned) {
        try {
            // The remote access has to belong to the resource of the request path
            var entity = remoteAccessJpaRepository.findById(remoteAccessId)
                    .filter(e -> resourceId == null || resourceId.equals(e.getResourceId()))
                    .orElseThrow(() -> new RemoteAccessNotFoundException(remoteAccessId, resourceId));

            try {
                var credential = resourceCredentialsManager.getCredentialByIdForUser(entity.getCredentialId(), jwtAccessToken);
                var hasOtherScopes = credential.getScopes().stream()
                        .anyMatch(scope -> !ResourceCredentialScope.REMOTE_ACCESS.equals(scope));

                resourceCredentialsManager.removeCredentialScopes(entity.getCredentialId(),
                        List.of(ResourceCredentialScope.REMOTE_ACCESS.name()), jwtAccessToken);
                resourceCredentialsManager.deleteCredentialEntityLink(
                        entity.getCredentialId(), ResourceCredentialEntityType.REMOTE_ACCESS,
                        remoteAccessId, false, jwtAccessToken);

                if (!hasOtherScopes) {
                    resourceCredentialsManager.deleteCredentialEntityLink(
                            entity.getCredentialId(), ResourceCredentialEntityType.RESOURCE,
                            resourceId, deleteCredentialIfOrphaned, jwtAccessToken);
                }
            } catch (FeignResponseException | CredentialRuntimeException e) {
                // Best effort: a missing or inaccessible credential must not block deleting the remote access
                LOG.warn("Failed to delete or unlink credential of remote access service '{}': {}", remoteAccessId, e.getMessage());
            }

            remoteAccessJpaRepository.deleteById(remoteAccessId);
            accessControlService.removeObjectFromAllPolicies(AccessControlObjectType.REMOTE_ACCESS, remoteAccessId);

            for (var listener : resourceUpdatedListeners) {
                listener.onResourceUpdated(resourceId, new UserContext(Set.of(), true));
            }
            LOG.info("Deleted remote access service '{}' of resource '{}'", remoteAccessId, resourceId);
        } catch (RemoteAccessNotFoundException e) {
            throw e;
        } catch (Exception e) {
            throw new RemoteAccessRuntimeException("Error while deleting remote access service: " + e.getMessage(), e);
        }
    }

    @Override
    public RemoteAccessDTOReadFull addRemoteAccessForResource(UUID resourceId, RemoteAccessCreateDTO remoteAccess,
                                                               String jwtAccessToken) {
        // Check the credential before anything is stored, so that a wrong credential leaves nothing behind
        String credentialPath;
        try {
            credentialPath = resourceCredentialsManager.getCredentialByIdForUser(remoteAccess.getCredentialId(), jwtAccessToken)
                    .getVaultPath();
        } catch (CredentialRuntimeException e) {
            throw new RemoteAccessCredentialInvalidException(remoteAccess.getCredentialId(), e);
        }

        RemoteAccessEntity entity = null;
        try {
            entity = new RemoteAccessEntity();
            entity.setResourceId(resourceId);
            entity.setConnectionType(remoteAccess.getConnectionType());
            entity.setCredentialId(remoteAccess.getCredentialId());
            entity.setCredentialPath(credentialPath);
            entity.setUsername(remoteAccess.getUsername());
            entity.setConnectionPort(remoteAccess.getConnectionPort());
            remoteAccessJpaRepository.save(entity);

            accessControlService.createSingleObjectPolicy(
                    POLICY_PREFIX + entity.getId(),
                    remoteAccess.getFullPathOwnerGroupId(),
                    AccessControlObjectType.REMOTE_ACCESS,
                    entity.getId());

            var credentialEntityLinks = List.of(
                    new CredentialEntityLinkCreateDTO(
                            ResourceCredentialEntityType.RESOURCE.toString(), resourceId.toString()),
                    new CredentialEntityLinkCreateDTO(
                            ResourceCredentialEntityType.REMOTE_ACCESS.toString(), entity.getId().toString())
            );
            resourceCredentialsManager.addEntityLinksToCredential(
                    remoteAccess.getCredentialId(), credentialEntityLinks, jwtAccessToken);

            for (var listener : resourceUpdatedListeners) {
                listener.onResourceUpdated(resourceId, new UserContext(Set.of(), true));
            }
            LOG.info("Added remote access '{}' for resource '{}'", entity.getId(), resourceId);
            publishAdded(resourceId, entity);

            return getRemoteAccessByIdOrThrow(resourceId, entity.getId(), jwtAccessToken);
        } catch (Exception ex) {
            removeIncompleteRemoteAccess(entity);
            throw new RemoteAccessRuntimeException("Error while adding remote access service: " + ex.getMessage(), ex);
        }
    }

    private void publishAdded(UUID resourceId, RemoteAccessEntity entity) {
        if (eventPublisher == null) {
            return;
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var jwt = authentication instanceof JwtAuthenticationToken token ? token : null;
        try {
            eventPublisher.publishEvent(new RemoteAccessAddedEvent(resourceId, entity.getId(),
                    entity.getConnectionType(), jwt));
        } catch (RuntimeException e) {
            // listeners must not undo the remote access
            LOG.warn("Listener of added remote access '{}' failed ({})", entity.getId(), e.getClass().getSimpleName());
        }
    }

    /** Removes a remote access whose creation failed half way, so that it does not block deleting the resource. */
    private void removeIncompleteRemoteAccess(RemoteAccessEntity entity) {
        if (entity == null || entity.getId() == null) {
            return;
        }
        try {
            remoteAccessJpaRepository.deleteById(entity.getId());
            accessControlService.removeObjectFromAllPolicies(AccessControlObjectType.REMOTE_ACCESS, entity.getId());
        } catch (Exception cleanupException) {
            LOG.error("Failed to remove incomplete remote access '{}'", entity.getId(), cleanupException);
        }
    }

    @Override
    public void registerResourceUpdatedListener(ResourceUpdatedListener resourceUpdatedListener) {
        this.resourceUpdatedListeners.add(resourceUpdatedListener);
    }

    private RemoteAccessDTOReadMinimal toMinimalDto(RemoteAccessEntity entity) {
        return new RemoteAccessDTOReadMinimal(
                entity.getId(),
                entity.getCredentialId(),
                entity.getUsername(),
                entity.getConnectionPort(),
                entity.getConnectionType(),
                entity.getCredentialPath()
        );
    }
}
