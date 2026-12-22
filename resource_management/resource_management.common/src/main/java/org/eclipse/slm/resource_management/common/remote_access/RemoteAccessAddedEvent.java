package org.eclipse.slm.resource_management.common.remote_access;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.UUID;

/**
 * Published after a remote access was added to a resource (e.g. to probe the target runtime of a new device).
 *
 * @param resourceId     the resource
 * @param remoteAccessId the new remote access
 * @param connectionType its connection type
 * @param jwt            identity of the caller who added it; null if the call had no user token
 */
public record RemoteAccessAddedEvent(UUID resourceId, UUID remoteAccessId, ConnectionType connectionType,
                                     JwtAuthenticationToken jwt) {

    @Override
    public String toString() {
        // no token in logs
        return "RemoteAccessAddedEvent[resourceId=" + resourceId + ", remoteAccessId=" + remoteAccessId
                + ", connectionType=" + connectionType + "]";
    }
}
