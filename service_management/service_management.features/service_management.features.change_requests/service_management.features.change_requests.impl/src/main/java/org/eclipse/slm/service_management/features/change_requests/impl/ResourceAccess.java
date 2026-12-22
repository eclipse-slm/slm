package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.resource_management.common.resources.ResourceAccessCheckRequest;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Which resources a caller may read, asked from the Resource Management with the caller's token
 * ({@code POST /resources/access-checks}). Fails closed.
 */
@Component
class ResourceAccess {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceAccess.class);

    private final ResourceManagementClientFactory resourceManagementClientFactory;

    ResourceAccess(ResourceManagementClientFactory resourceManagementClientFactory) {
        this.resourceManagementClientFactory = resourceManagementClientFactory;
    }

    boolean mayRead(Caller caller, UUID resourceId) {
        return resourceId != null && this.readable(caller, List.of(resourceId)).contains(resourceId);
    }

    /**
     * The owner groups of the resource as they are now; fails closed: throws if they cannot be read, so nothing is
     * given to the wrong owners.
     */
    Set<String> currentOwnerGroups(Caller caller, UUID resourceId) {
        if (resourceId == null) {
            return Set.of();
        }
        try {
            var response = this.resourceManagementClientFactory.createWithBearerTokenAuth(caller.token()).resources()
                    .getOwnerGroupsOfResource(resourceId);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                throw new IllegalStateException("status " + response.getStatusCode());
            }
            return response.getBody();
        } catch (Exception e) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Owner groups of resource [" + resourceId + "] could not be read", e);
        }
    }

    /** The owner groups of the resource (empty if they cannot be read). */
    Set<String> ownerGroups(Caller caller, UUID resourceId) {
        if (resourceId == null) {
            return Set.of();
        }
        try {
            var response = this.resourceManagementClientFactory.createWithBearerTokenAuth(caller.token()).resources()
                    .getOwnerGroupsOfResource(resourceId);
            return response.getBody() == null ? Set.of() : response.getBody();
        } catch (Exception e) {
            LOG.warn("Owner groups of resource [{}] could not be read ({})", resourceId, e.getClass().getSimpleName());
            return Set.of();
        }
    }

    Set<UUID> readable(Caller caller, Collection<UUID> resourceIds) {
        var result = new HashSet<UUID>();
        if (resourceIds.isEmpty()) {
            return result;
        }
        var ids = new ArrayList<>(new HashSet<>(resourceIds));
        try {
            var resources = this.resourceManagementClientFactory.createWithBearerTokenAuth(caller.token()).resources();
            for (int i = 0; i < ids.size(); i += ResourceAccessCheckRequest.MAX_RESOURCE_IDS) {
                var chunk = ids.subList(i, Math.min(ids.size(), i + ResourceAccessCheckRequest.MAX_RESOURCE_IDS));
                var response = resources.checkResourceAccess(new ResourceAccessCheckRequest(List.copyOf(chunk)));
                if (response.getBody() != null && response.getBody().readable() != null) {
                    result.addAll(response.getBody().readable());
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("Access check of resources at the Resource Management failed ({}), no resource readable",
                    e.getClass().getSimpleName());
            return Set.of();
        }
        return result;
    }
}
