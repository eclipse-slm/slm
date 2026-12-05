package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads resources for the AAS providers with the identity of the Resource Management service (as the old DeviceInfo
 * service did), and maps AAS ids to resource ids.
 */
@Component
public class ResourceAccess {

    private final ResourcesManager resourcesManager;

    private final KeycloakServiceClient keycloakServiceClient;

    // Lazy: the ResourcesManager depends on the ResourcesAasHandler, which needs the AAS endpoint and thus the providers
    public ResourceAccess(@Lazy ResourcesManager resourcesManager, KeycloakServiceClient keycloakServiceClient) {
        this.resourcesManager = resourcesManager;
        this.keycloakServiceClient = keycloakServiceClient;
    }

    public Optional<BasicResource> find(UUID resourceId) {
        try {
            var userContext = UserContext.fromJwt(keycloakServiceClient.getJwtAuthentication());
            return resourcesManager.getResourceById(resourceId, userContext);
        } catch (SSLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The resource id of an AAS id {@code Resource_<uuid>}; empty for any other id. */
    public static Optional<UUID> resourceId(String shellId) {
        if (shellId == null || !shellId.startsWith(ResourceAas.AAS_ID_PREFIX)) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(shellId.substring(ResourceAas.AAS_ID_PREFIX.length())));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
