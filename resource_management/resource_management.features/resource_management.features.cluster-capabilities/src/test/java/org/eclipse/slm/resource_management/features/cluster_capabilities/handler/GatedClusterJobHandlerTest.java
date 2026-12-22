package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.eclipse.slm.resource_management.features.cluster_capabilities.model.ClusterCreateRequest;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;
import java.util.Optional;
import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GatedClusterJobHandlerTest {

    private final ClusterCreateFunctions create = mock(ClusterCreateFunctions.class);
    private final ClusterDeleteFunctions delete = mock(ClusterDeleteFunctions.class);
    private final ClusterScaleFunctions scale = mock(ClusterScaleFunctions.class);
    private final ClusterGetFunctions get = mock(ClusterGetFunctions.class);
    private final CapabilityJpaRepository capabilities = mock(CapabilityJpaRepository.class);
    private final UUID cluster = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    /** Only the payload is read: neither windows nor the database are needed. */
    private final ResourceJobGate gate = new ResourceJobGate(null, null, json, null, null, null);
    private final DelayedJobToken token = DelayedJobToken.of(new JwtAuthenticationToken(Jwt.withTokenValue("sa")
            .header("alg", "none").subject("resource-management").build(), List.of(), "sa"), "user-1");

    private GatedResourceJob job(ResourceJobKind kind, Object request, UUID... resourceIds) {
        var job = new GatedResourceJob(UUID.randomUUID());
        job.setKind(kind);
        job.setResourceIds(List.of(resourceIds));
        job.setPayload(json.writeValueAsString(request));
        return job;
    }

    private final GatedClusterJobHandler handler = new GatedClusterJobHandler(
            new ClusterHandler(create, delete, scale, get, capabilities), gate);

    @Test
    void createdClusterHasItsOwnIdAsResourceId() throws Exception {
        var capability = new DeploymentCapability(UUID.randomUUID());
        capability.setName("K3s");
        capability.setCapabilityClass("DeploymentCapability");
        when(capabilities.findById(capability.getId())).thenReturn(Optional.of(capability));
        var request = new ClusterCreateRequest(capability.getId());
        request.setClusterMembers(Map.of(member, "k3s_server"));
        request.setFullPathOwnerGroupId("/users/user-1");

        handler.start(job(ResourceJobKind.CLUSTER_CREATE, GatedClusterJobHandler.Request.create(request), member), token);

        var created = ArgumentCaptor.forClass(ClusterCapabilityService.class);
        var createRequest = ArgumentCaptor.forClass(ClusterCreateRequest.class);
        verify(create).create(created.capture(), eq(token), createRequest.capture());
        assertThat(created.getValue().getResourceId()).isEqualTo(created.getValue().getServiceId());
        assertThat(created.getValue().getMemberMapping()).containsEntry(member, "k3s_server");
        assertThat(createRequest.getValue().getFullPathOwnerGroupId()).isEqualTo("/users/user-1");
    }

    @Test
    void scalesAndDeletes() throws Exception {
        when(get.getClusterMembers(cluster)).thenReturn(List.of(member));

        handler.start(job(ResourceJobKind.CLUSTER_SCALE, GatedClusterJobHandler.Request.add(cluster, other),
                cluster, member, other), token);
        handler.start(job(ResourceJobKind.CLUSTER_SCALE, GatedClusterJobHandler.Request.remove(cluster, member),
                cluster, member), token);
        handler.start(job(ResourceJobKind.CLUSTER_DELETE, GatedClusterJobHandler.Request.delete(cluster),
                cluster, member), token);

        verify(scale).scaleUp(token, cluster, other);
        verify(scale).scaleDown(token, cluster, member);
        verify(delete).delete(token, cluster);
    }

    @Test
    void failsWhenMembersWereAddedMeanwhile() {
        when(get.getClusterMembers(cluster)).thenReturn(List.of(member, other));

        assertThatThrownBy(() -> handler.start(job(ResourceJobKind.CLUSTER_DELETE,
                GatedClusterJobHandler.Request.delete(cluster), cluster, member), token))
                .isInstanceOf(ResponseStatusException.class);
        verify(delete, never()).delete(any(), any());
    }
}
