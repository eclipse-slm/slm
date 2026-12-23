package org.eclipse.slm.resource_management.common.remote_access;

import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.resource_management.common.resources.ResourceUpdatedListener;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface RemoteAccessManager {

    List<RemoteAccessDTOReadMinimal> getRemoteAccessesOfResource(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken);

    /** As above in the given access mode; the variant without a mode means {@link AccessMode#WRITE}. */
    List<RemoteAccessDTOReadMinimal> getRemoteAccessesOfResource(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken, AccessMode mode);

    List<UUID> getRemoteAccessIdsOfResource(UUID resourceId);

    /** The remote accesses of many resources at once; resources without any are missing in the result. */
    Map<UUID, List<UUID>> getRemoteAccessIdsOfResources(Collection<UUID> resourceIds);

    List<UUID> getRemoteAccessIdsOfResource(UUID resourceId, JwtAuthenticationToken jwtAuthenticationToken);

    RemoteAccessDTOReadFull getRemoteAccessByIdOrThrow(UUID resourceId, UUID remoteAccessId, String jwtAccessToken) throws RemoteAccessRuntimeException;

    void deleteRemoteAccessById(UUID resourceId, UUID remoteAccessId, String jwtAccessToken, boolean deleteCredentialIfOrphaned);

    RemoteAccessDTOReadFull addRemoteAccessForResource(
            UUID resourceId,
            RemoteAccessCreateDTO remoteAccess,
            String userAccessToken
    );

    void registerResourceUpdatedListener(ResourceUpdatedListener resourceUpdatedListener);

}
