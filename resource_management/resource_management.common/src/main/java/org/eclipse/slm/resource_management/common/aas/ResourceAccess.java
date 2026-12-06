package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * Reads resources for the AAS providers with the identity of the caller, so that the AAS API shows the same resources
 * as the REST API, and maps AAS ids to resource ids. The service account of the Resource Management owns no resources
 * and therefore saw none.
 */
@Component
public class ResourceAccess {

    private final ResourcesManager resourcesManager;

    // Lazy: the ResourcesManager depends on the ResourcesAasHandler, which needs the AAS endpoint and thus the providers
    public ResourceAccess(@Lazy ResourcesManager resourcesManager) {
        this.resourcesManager = resourcesManager;
    }

    /**
     * The resource, if the caller may see it. The providers run in the request thread of the AAS endpoint, also when
     * the submodel values aggregator calls the endpoint in process; without an authenticated caller there is none.
     */
    public Optional<BasicResource> find(UUID resourceId) {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken caller)) {
            return Optional.empty();
        }
        return resourcesManager.getResourceById(resourceId, UserContext.fromJwt(caller));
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
