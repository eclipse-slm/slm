package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.eclipse.slm.resource_management.common.resources.ResourceAccessDetails;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    private final AccessControlService accessControlService;

    // Lazy: the ResourcesManager depends on the ResourcesAasHandler, which needs the AAS endpoint and thus the providers
    public ResourceAccess(@Lazy ResourcesManager resourcesManager, ResourceJpaRepository resourceJpaRepository,
                          AccessControlService accessControlService) {
        this.resourcesManager = resourcesManager;
        this.resourceJpaRepository = resourceJpaRepository;
        this.accessControlService = accessControlService;
    }

    /**
     * The resources among the given ones whose AAS submodels the caller may read (see {@link #mayReadAas}), for
     * services that serve submodels of resources themselves (access check endpoint). Unknown ids are not readable;
     * without an authenticated caller nothing is.
     */
    public Set<UUID> readableForAas(Collection<UUID> resourceIds) {
        if (resourceIds.isEmpty()
                || !(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken caller)) {
            return Set.of();
        }
        var existing = new HashSet<>(resourceJpaRepository.findExistingIds(new HashSet<>(resourceIds)));
        if (isResourceReader(caller)) {
            return existing;
        }
        // empty: an admin, who may access every resource
        accessControlService.getAccessibleObjectIds(UserContext.fromJwt(caller), AccessControlObjectType.RESOURCE)
                .ifPresent(existing::retainAll);
        return existing;
    }

    /**
     * The resources among the given ones that the caller may read, with their current address and whether the caller
     * may change them. {@link #ROLE_RESOURCE_READER} only allows reading.
     */
    public List<ResourceAccessDetails> accessDetails(Collection<UUID> resourceIds) {
        if (resourceIds.isEmpty()
                || !(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken caller)) {
            return List.of();
        }
        var user = UserContext.fromJwt(caller);
        var readable = new HashSet<>(resourceIds);
        if (!isResourceReader(caller)) {
            // empty: an admin or the system role, who may read every resource
            accessControlService.getAccessibleObjectIds(user, AccessControlObjectType.RESOURCE, AccessMode.READ)
                    .ifPresent(readable::retainAll);
        }
        if (readable.isEmpty()) {
            return List.of();
        }
        // empty: an admin, who may change every resource
        var changeable = accessControlService.getAccessibleObjectIds(user, AccessControlObjectType.RESOURCE, AccessMode.WRITE);
        return resourceJpaRepository.findByIdIn(readable).stream()
                .map(r -> new ResourceAccessDetails(r.getId(),
                        changeable.map(ids -> ids.contains(r.getId())).orElse(true), r.getIp(), r.getHostname()))
                .toList();
    }

    /**
     * The given resources the caller may read, and those of the ids that are clusters (capability services) the caller
     * has access to: a change of a cluster names the cluster itself besides its members.
     */
    public Set<UUID> readable(Collection<UUID> ids) {
        var readable = new HashSet<>(this.readableForAas(ids));
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken caller) {
            var user = UserContext.fromJwt(caller);
            ids.stream().filter(id -> !readable.contains(id))
                    .filter(id -> accessControlService.hasAccess(AccessControlObjectType.CAPABILITY_SERVICE, id, user))
                    .toList().forEach(readable::add);
        }
        return readable;
    }

    private static boolean isResourceReader(JwtAuthenticationToken caller) {
        return caller.getAuthorities().stream().anyMatch(a -> ("ROLE_" + ROLE_RESOURCE_READER).equals(a.getAuthority()));
    }

    /**
     * Whether the caller may read the AAS submodels of the resource that only describe it to machines (the AID): if it
     * may see the resource, or if it has the realm role {@value #ROLE_RESOURCE_READER}.
     */
    public boolean mayReadAas(UUID resourceId) {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken caller)) {
            return false;
        }
        if (isResourceReader(caller)) {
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
