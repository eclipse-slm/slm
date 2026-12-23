package org.eclipse.slm.notification_service.service.app.messaging.resources;

import org.eclipse.slm.notification_service.service.app.messaging.UserUtils;
import org.eclipse.slm.resource_management.service.client.ResourcesApiClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves and caches the users associated with a resource, so that users can still be notified after the
 * resource (and its owner-group access policy) has been deleted.
 *
 * <p>The cache starts empty and warms lazily as {@link #refresh} or {@link #getUserIds} is called (typically
 * driven by {@code ResourceEventMessage} CREATED/UPDATED events) rather than by scanning all resources at
 * startup, since resource ownership now lives in resource_management's own database and is reached here only
 * through its REST API, not through a shared backend both services could enumerate directly.
 */
@Component
public class ResourceUserResolver {

    private final static Logger LOG = LoggerFactory.getLogger(ResourceUserResolver.class);

    private final UserUtils userUtils;

    private final ResourcesApiClient resourcesApiClient;

    private final Map<UUID, List<String>> resourceIdToUserIdsCache = new ConcurrentHashMap<>();

    public ResourceUserResolver(UserUtils userUtils, ResourcesApiClient resourcesApiClient) {
        this.userUtils = userUtils;
        this.resourcesApiClient = resourcesApiClient;
    }

    public List<String> refresh(UUID resourceId) {
        List<String> userIds;
        try {
            var ownerGroups = this.resourcesApiClient.getOwnerGroupsOfResource(resourceId).getBody();
            userIds = this.userUtils.getUserIdsFromGroups(ownerGroups != null ? ownerGroups : Set.of());
        } catch (Exception e) {
            LOG.warn("Failed to resolve owner groups for resource '{}': {}", resourceId, e.getMessage());
            userIds = new ArrayList<>();
        }
        this.resourceIdToUserIdsCache.put(resourceId, userIds);
        return userIds;
    }

    /**
     * Records already-resolved userIds for a resource without making a network call. Used by
     * {@link ResourceEventMessageListener}, which resolves owner groups from the event payload itself and
     * shares the result here so {@link #getUserIds} (used by AAS lifecycle notifications) stays warm and keeps
     * working after the resource (and its access policy) is deleted.
     */
    public void put(UUID resourceId, List<String> userIds) {
        this.resourceIdToUserIdsCache.put(resourceId, userIds);
    }

    public List<String> evict(UUID resourceId) {
        var userIds = this.resourceIdToUserIdsCache.remove(resourceId);
        return userIds != null ? userIds : new ArrayList<>();
    }

    public List<String> getUserIds(UUID resourceId) {
        var userIds = this.resourceIdToUserIdsCache.get(resourceId);
        return userIds != null ? userIds : refresh(resourceId);
    }

    public Set<UUID> getKnownResourceIds() {
        return new HashSet<>(this.resourceIdToUserIdsCache.keySet());
    }
}
