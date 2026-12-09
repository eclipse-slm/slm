package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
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

    /**
     * Realm role of service accounts that may read the AAS of every resource (prometheus-aas). Only for reads through
     * {@link #mayReadAas}: not for the REST API and never for writes.
     */
    public static final String ROLE_RESOURCE_READER = "slm-resource-reader";

    private final ResourcesManager resourcesManager;

    private final ResourceJpaRepository resourceJpaRepository;

    // Lazy: the ResourcesManager depends on the ResourcesAasHandler, which needs the AAS endpoint and thus the providers
    public ResourceAccess(@Lazy ResourcesManager resourcesManager, ResourceJpaRepository resourceJpaRepository) {
        this.resourcesManager = resourcesManager;
        this.resourceJpaRepository = resourceJpaRepository;
    }

    /**
     * Whether the caller may read the AAS submodels of the resource that only describe it to machines (the AID): if it
     * may see the resource, or if it has the realm role {@value #ROLE_RESOURCE_READER}.
     */
    public boolean mayReadAas(UUID resourceId) {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken caller)) {
            return false;
        }
        if (caller.getAuthorities().stream().anyMatch(a -> ("ROLE_" + ROLE_RESOURCE_READER).equals(a.getAuthority()))) {
            return resourceJpaRepository.existsById(resourceId);
        }
        return find(resourceId).isPresent();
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
