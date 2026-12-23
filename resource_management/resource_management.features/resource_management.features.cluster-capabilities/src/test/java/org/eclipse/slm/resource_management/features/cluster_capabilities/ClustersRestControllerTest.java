package org.eclipse.slm.resource_management.features.cluster_capabilities;

import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import com.c4_soft.springaddons.security.oauth2.test.annotations.Claims;
import com.c4_soft.springaddons.security.oauth2.test.annotations.OpenIdClaims;
import com.c4_soft.springaddons.security.oauth2.test.annotations.StringArrayClaim;
import com.c4_soft.springaddons.security.oauth2.test.annotations.WithMockJwtAuth;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterHandler;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.junit.jupiter.api.Test;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.Optional;
import org.mockito.ArgumentCaptor;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ClustersRestController.class)
@ContextConfiguration(classes = { ClustersRestController.class })
@AutoConfigureMockMvc(addFilters = false)
@WithMockJwtAuth(claims = @OpenIdClaims(iss = "https://localhost/auth/realms/vfk", sub = "u", preferredUsername = "testUser123",
        otherClaims = @Claims(stringArrayClaims = @StringArrayClaim(name = "groups", value = { "/users/u" }))))
@ActiveProfiles("test")
class ClustersRestControllerTest {

    private final UUID clusterId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ClusterHandler clusterHandler;

    @MockitoBean
    private CapabilityJpaRepository capabilityJpaRepository;

    @MockitoBean
    private AccessControlService accessControlService;

    @MockitoBean
    private org.eclipse.slm.resource_management.common.jobguard.ResourceJobGuard resourceJobGuard;

    @MockitoBean
    private ResourceJobGate resourceJobGate;

    private GatedResourceJob waits() {
        var job = new GatedResourceJob(UUID.randomUUID());
        when(resourceJobGate.gate(any(), anyBoolean(), any(), any(), any())).thenReturn(Optional.of(job));
        return job;
    }

    private void access(String objectType, UUID objectId, boolean granted) {
        when(accessControlService.hasAccess(eq(objectType), eq(objectId), any())).thenReturn(granted);
    }

    @Test
    void clusterListIsFilteredForTheUser() throws Exception {
        when(clusterHandler.getClusters(any())).thenReturn(List.of());

        mockMvc.perform(get("/resources/clusters")).andExpect(status().isOk());

        verify(clusterHandler).getClusters(any());
    }

    @Test
    void membersOfInaccessibleClusterAreNotFound() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, false);

        mockMvc.perform(get("/resources/clusters/" + clusterId + "/members")).andExpect(status().isNotFound());

        verifyNoInteractions(clusterHandler);
    }

    @Test
    void deleteOfInaccessibleClusterIsNotFound() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, false);

        mockMvc.perform(delete("/resources/clusters/" + clusterId).with(csrf())).andExpect(status().isNotFound());

        verifyNoInteractions(clusterHandler);
    }

    @Test
    void inaccessibleResourceCannotBeAddedAsMember() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);
        access(AccessControlObjectType.RESOURCE, resourceId, false);

        mockMvc.perform(post("/resources/clusters/" + clusterId + "/members").with(csrf())
                        .param("resourceId", resourceId.toString()))
                .andExpect(status().isNotFound());

        verifyNoInteractions(clusterHandler);
    }

    @Test
    void accessibleResourceIsAddedAsMember() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);
        access(AccessControlObjectType.RESOURCE, resourceId, true);

        mockMvc.perform(post("/resources/clusters/" + clusterId + "/members").with(csrf())
                        .param("resourceId", resourceId.toString()))
                .andExpect(status().isOk());

        verify(clusterHandler).scaleUp(any(), eq(clusterId), eq(resourceId));
    }

    @Test
    void clusterWithInaccessibleMemberIsNotCreated() throws Exception {
        access(AccessControlObjectType.RESOURCE, resourceId, false);

        mockMvc.perform(post("/resources/clusters").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clusterTypeId\":\"" + UUID.randomUUID() + "\",\"skipInstall\":false,"
                                + "\"clusterMembers\":{\"" + resourceId + "\":\"worker\"}}"))
                .andExpect(status().isNotFound());

        verifyNoInteractions(clusterHandler, capabilityJpaRepository);
    }

    private String createRequest(boolean skipInstall) {
        return "{\"clusterTypeId\":\"" + UUID.randomUUID() + "\",\"skipInstall\":" + skipInstall
                + ",\"clusterMembers\":{\"" + resourceId + "\":\"k3s_server\"}}";
    }

    private void create(boolean skipInstall, int expectedStatus) throws Exception {
        access(AccessControlObjectType.RESOURCE, resourceId, true);
        mockMvc.perform(post("/resources/clusters").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(createRequest(skipInstall))).andExpect(status().is(expectedStatus));
    }

    @Test
    void clusterIsCreatedWithOpenWindow() throws Exception {
        create(false, 200);

        verify(clusterHandler).create(any(), any());
    }

    @Test
    void createWaitsForTheWindowsOfTheMembers() throws Exception {
        waits();

        create(false, 202);

        verify(clusterHandler, never()).create(any(), any());
    }

    @Test
    void createWithoutInstallDoesNotWait() throws Exception {
        waits();

        create(true, 200);

        verify(clusterHandler).create(any(), any());
    }

    @Test
    void scalingAndDeletingWait() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);
        access(AccessControlObjectType.RESOURCE, resourceId, true);
        var job = waits();
        var members = "/resources/clusters/" + clusterId + "/members";

        for (var request : List.of(post(members).param("resourceId", resourceId.toString()),
                delete(members).param("resourceId", resourceId.toString()),
                delete("/resources/clusters/" + clusterId))) {
            mockMvc.perform(request.with(csrf())).andExpect(status().isAccepted())
                    .andExpect(header().string("Location", "/resources/gated-jobs/" + job.getId()));
        }

        verify(clusterHandler, never()).scaleUp(any(), any(), any());
        verify(clusterHandler, never()).scaleDown(any(), any(), any());
        verify(clusterHandler, never()).delete(any(), any());
    }

    @Test
    void forceDeleteRunsNoJobAndDoesNotWait() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);
        waits();

        mockMvc.perform(delete("/resources/clusters/" + clusterId).param("force", "true").with(csrf()))
                .andExpect(status().isOk());

        verify(clusterHandler).forceDelete(any(), eq(clusterId));
    }

    @Test
    void forceDeleteGoesToTheForceDelete() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);

        mockMvc.perform(delete("/resources/clusters/" + clusterId).param("force", "true").with(csrf()))
                .andExpect(status().isOk());

        verify(clusterHandler).forceDelete(any(), eq(clusterId));
        verify(clusterHandler, never()).delete(any(), any());
    }

    @Test
    void deleteWithoutForceUninstalls() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);

        mockMvc.perform(delete("/resources/clusters/" + clusterId).with(csrf()))
                .andExpect(status().isOk());

        verify(clusterHandler).delete(any(), eq(clusterId));
        verify(clusterHandler, never()).forceDelete(any(), any());
    }

    @Test
    void addingAMemberChecksClusterMembersAndNewResource() throws Exception {
        var existingMember = UUID.randomUUID();
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);
        access(AccessControlObjectType.RESOURCE, resourceId, true);
        when(clusterHandler.getClusterMembers(clusterId)).thenReturn(List.of(existingMember));

        mockMvc.perform(post("/resources/clusters/" + clusterId + "/members").with(csrf())
                        .param("resourceId", resourceId.toString()))
                .andExpect(status().isOk());

        verify(resourceJobGuard).needsApproval(org.eclipse.slm.resource_management.common.jobguard.ResourceOperation.of(
                org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind.CLUSTER_SCALE,
                clusterId, existingMember, resourceId));
    }

    @Test
    void jobsUnderChangeControlWaitForApproval() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);
        when(resourceJobGuard.needsApproval(any())).thenReturn(true);
        when(resourceJobGate.gate(any(), eq(true), any(), any(), any()))
                .thenReturn(Optional.of(new GatedResourceJob(UUID.randomUUID())));

        create(false, 202);
        mockMvc.perform(delete("/resources/clusters/" + clusterId).with(csrf())).andExpect(status().isAccepted());

        verify(clusterHandler, never()).create(any(), any());
        verify(clusterHandler, never()).delete(any(), any());
    }

    @Test
    void forceDeleteUnderChangeControlIsAConflict() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);
        org.mockito.Mockito.doThrow(new org.eclipse.slm.resource_management.common.jobguard
                        .ResourceUnderChangeControlException("under change control"))
                .when(resourceJobGuard).check(any());

        mockMvc.perform(delete("/resources/clusters/" + clusterId).param("force", "true").with(csrf()))
                .andExpect(status().isConflict());

        verify(clusterHandler, never()).delete(any(), any());
        verify(clusterHandler, never()).forceDelete(any(), any());
    }
}
