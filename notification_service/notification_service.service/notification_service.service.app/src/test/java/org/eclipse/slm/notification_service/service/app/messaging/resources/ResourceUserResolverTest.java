package org.eclipse.slm.notification_service.service.app.messaging.resources;

import org.eclipse.slm.notification_service.service.app.messaging.UserUtils;
import org.eclipse.slm.resource_management.service.client.ResourcesApiClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ResourceUserResolverTest {

    private final UUID id = UUID.randomUUID();

    private UserUtils userUtils;

    private ResourcesApiClient resourcesApiClient;

    private ResourceUserResolver resolver;

    @BeforeEach
    void setUp() {
        userUtils = mock(UserUtils.class);
        resourcesApiClient = mock(ResourcesApiClient.class);
        resolver = new ResourceUserResolver(userUtils, resourcesApiClient);
    }

    @Test
    void refreshLoadsAndCaches() {
        when(resourcesApiClient.getOwnerGroupsOfResource(id)).thenReturn(ResponseEntity.ok(Set.of("/Org/CustomerA")));
        when(userUtils.getUserIdsFromGroups(Set.of("/Org/CustomerA"))).thenReturn(List.of("u1"));

        assertThat(resolver.refresh(id)).containsExactly("u1");
        assertThat(resolver.getUserIds(id)).containsExactly("u1");
        verify(resourcesApiClient, times(1)).getOwnerGroupsOfResource(id);
    }

    @Test
    void refreshFallsBackToEmptyOnClientFailure() {
        when(resourcesApiClient.getOwnerGroupsOfResource(id)).thenThrow(new RuntimeException("boom"));

        assertThat(resolver.refresh(id)).isEmpty();
        verifyNoInteractions(userUtils);
    }

    @Test
    void putStoresAlreadyResolvedUserIdsWithoutCallingTheClient() {
        resolver.put(id, List.of("u1"));

        assertThat(resolver.getUserIds(id)).containsExactly("u1");
        verifyNoInteractions(resourcesApiClient);
    }

    @Test
    void evictReturnsCachedAndRemoves() {
        resolver.put(id, List.of("u1"));

        assertThat(resolver.evict(id)).containsExactly("u1");
        assertThat(resolver.getKnownResourceIds()).doesNotContain(id);
    }

    @Test
    void evictUnknownReturnsEmpty() {
        assertThat(resolver.evict(UUID.randomUUID())).isEmpty();
    }

    @Test
    void getUserIdsFallsBackToRefreshOnMiss() {
        when(resourcesApiClient.getOwnerGroupsOfResource(id)).thenReturn(ResponseEntity.ok(Set.of("/Org/CustomerB")));
        when(userUtils.getUserIdsFromGroups(Set.of("/Org/CustomerB"))).thenReturn(List.of("u2"));

        assertThat(resolver.getUserIds(id)).containsExactly("u2");
        assertThat(resolver.getKnownResourceIds()).contains(id);
    }
}
