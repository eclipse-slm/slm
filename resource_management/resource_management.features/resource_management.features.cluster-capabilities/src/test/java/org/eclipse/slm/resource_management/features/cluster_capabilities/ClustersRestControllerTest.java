package org.eclipse.slm.resource_management.features.cluster_capabilities;

import com.c4_soft.springaddons.security.oauth2.test.annotations.Claims;
import com.c4_soft.springaddons.security.oauth2.test.annotations.OpenIdClaims;
import com.c4_soft.springaddons.security.oauth2.test.annotations.StringArrayClaim;
import com.c4_soft.springaddons.security.oauth2.test.annotations.WithMockJwtAuth;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.eclipse.slm.resource_management.features.cluster_capabilities.handler.ClusterHandler;
import org.eclipse.slm.resource_management.features.capabilities.persistence.CapabilityJpaRepository;
import org.junit.jupiter.api.Test;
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

    @Test
    void createdClusterHasItsOwnIdAsResourceId() throws Exception {
        access(AccessControlObjectType.RESOURCE, resourceId, true);
        var capabilityId = UUID.randomUUID();
        var capability = new DeploymentCapability(capabilityId);
        capability.setName("K3s");
        capability.setCapabilityClass("DeploymentCapability");
        when(capabilityJpaRepository.findById(capabilityId)).thenReturn(Optional.of(capability));

        mockMvc.perform(post("/resources/clusters").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clusterTypeId\":\"" + capabilityId + "\",\"skipInstall\":false,"
                                + "\"clusterMembers\":{\"" + resourceId + "\":\"k3s_server\"}}"))
                .andExpect(status().isOk());

        var created = ArgumentCaptor.forClass(ClusterCapabilityService.class);
        verify(clusterHandler).create(created.capture(), any(), any());
        assertThat(created.getValue().getResourceId()).isEqualTo(created.getValue().getServiceId());
        assertThat(created.getValue().getMemberMapping()).containsEntry(resourceId, "k3s_server");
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

        verify(resourceJobGuard).check(org.eclipse.slm.resource_management.common.jobguard.ResourceOperation.of(
                org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind.CLUSTER_SCALE,
                clusterId, existingMember, resourceId));
    }

    @Test
    void deleteUnderChangeControlIsAConflictAndStartsNoJob() throws Exception {
        access(AccessControlObjectType.CAPABILITY_SERVICE, clusterId, true);
        org.mockito.Mockito.doThrow(new org.eclipse.slm.resource_management.common.jobguard
                        .ResourceUnderChangeControlException("under change control"))
                .when(resourceJobGuard).check(any());

        mockMvc.perform(delete("/resources/clusters/" + clusterId).with(csrf()))
                .andExpect(status().isConflict());

        verify(clusterHandler, never()).delete(any(), any());
        verify(clusterHandler, never()).forceDelete(any(), any());
    }
}
