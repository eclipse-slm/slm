package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import java.util.Optional;
import org.eclipse.slm.resource_management.features.production_windows.jobs.GatedResourceJob;
import org.eclipse.slm.resource_management.features.production_windows.jobs.ResourceJobGate;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.junit.jupiter.api.BeforeEach;
import com.c4_soft.springaddons.security.oauth2.test.annotations.Claims;
import com.c4_soft.springaddons.security.oauth2.test.annotations.OpenIdClaims;
import com.c4_soft.springaddons.security.oauth2.test.annotations.StringArrayClaim;
import com.c4_soft.springaddons.security.oauth2.test.annotations.WithMockJwtAuth;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobGuard;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.common.jobguard.ResourceOperation;
import org.eclipse.slm.resource_management.common.jobguard.ResourceUnderChangeControlException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CapabilityJobsRestController.class)
@ContextConfiguration(classes = { CapabilityJobsRestController.class })
@AutoConfigureMockMvc(addFilters = false)
@WithMockJwtAuth(claims = @OpenIdClaims(iss = "https://localhost/auth/realms/vfk", preferredUsername = "testUser123",
        otherClaims = @Claims(stringArrayClaims = @StringArrayClaim(name = "groups", value = { "/users/u" }))))
@ActiveProfiles("test")
class CapabilityJobsRestControllerTest {

    private final UUID resourceId = UUID.randomUUID();
    private final UUID capabilityId = UUID.randomUUID();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CapabilityJobService capabilityJobService;

    @MockitoBean
    private ResourceJobGuard resourceJobGuard;

    @MockitoBean
    private AccessControlService accessControlService;

    @MockitoBean
    private ResourceJobGate resourceJobGate;

    @MockitoBean
    private org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager capabilitiesManager;

    private GatedResourceJob waits() {
        var job = new GatedResourceJob(UUID.randomUUID());
        when(resourceJobGate.gate(any(), anyBoolean(), any(), any(), any())).thenReturn(Optional.of(job));
        return job;
    }

    @BeforeEach
    void callerHasAccessToTheResource() {
        resourceAccess(true);
    }

    private void resourceAccess(boolean access) {
        when(accessControlService.hasAccess(eq(AccessControlObjectType.RESOURCE), eq(resourceId), any()))
                .thenReturn(access);
        when(accessControlService.hasAccess(eq(AccessControlObjectType.RESOURCE), eq(resourceId), any(), eq(AccessMode.READ)))
                .thenReturn(access);
    }

    @Test
    void whoMayOnlyReadTheResourceSeesItsJobsButStartsNone() throws Exception {
        when(accessControlService.hasAccess(eq(AccessControlObjectType.RESOURCE), eq(resourceId), any())).thenReturn(false);

        mockMvc.perform(get("/resources/{id}/capabilities/jobs", resourceId)).andExpect(status().isOk());
        installCapability().andExpect(status().isNotFound());
        verifyNoInteractions(resourceJobGuard, resourceJobGate);
    }

    private org.springframework.test.web.servlet.ResultActions installCapability() throws Exception {
        return installCapability("/users/u");
    }

    private org.springframework.test.web.servlet.ResultActions installCapability(String fullPathOwnerGroupId) throws Exception {
        return mockMvc.perform(put("/resources/" + resourceId + "/capabilities")
                .with(csrf())
                .param("capabilityId", capabilityId.toString())
                .param("fullPathOwnerGroupId", fullPathOwnerGroupId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"));
    }

    private void initCapabilityJobThrows(RuntimeException exception) throws Exception {
        doThrow(exception).when(capabilityJobService).initCapabilityJob(any(), eq(resourceId), eq(capabilityId),
                anyBoolean(), anyMap(), anyBoolean(), anyString());
    }

    @Test
    void installOfAlreadyInstalledCapabilityIsAConflict() throws Exception {
        initCapabilityJobThrows(new CapabilityAlreadyInstalledException(resourceId, capabilityId, "docker"));

        installCapability()
                .andExpect(status().isConflict())
                .andExpect(result -> assertThat(result.getResolvedException())
                        .isInstanceOf(CapabilityAlreadyInstalledException.class));
    }

    @Test
    void installWhileUncompletedCapabilityJobExistsIsAConflict() throws Exception {
        initCapabilityJobThrows(new UncompletedCapabilityJobExistsException(resourceId, capabilityId, UUID.randomUUID(),
                CapabilityJobState.INSTALLING));

        installCapability().andExpect(status().isConflict());
    }

    @Test
    void installOfCapabilityIsAccepted() throws Exception {
        installCapability().andExpect(status().isOk());
        verify(resourceJobGuard).needsApproval(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, resourceId));
    }

    @Test
    void installOnResourceUnderChangeControlWaitsForApproval() throws Exception {
        var job = new GatedResourceJob(UUID.randomUUID());
        when(resourceJobGuard.needsApproval(any())).thenReturn(true);
        when(resourceJobGate.gate(any(), eq(true), any(), any(), any())).thenReturn(Optional.of(job));

        installCapability().andExpect(status().isAccepted());
        verifyNoInteractions(capabilityJobService);
    }

    @Test
    void refusedCallersStartAndRequestNothing() throws Exception {
        when(resourceJobGuard.needsApproval(any()))
                .thenThrow(new org.springframework.security.access.AccessDeniedException("agent"));

        // answered with 403 by the security filter chain, which this test does not have
        org.assertj.core.api.Assertions.assertThatThrownBy(this::installCapability)
                .hasRootCauseInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(this::uninstallCapability)
                .hasRootCauseInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(capabilityJobService, resourceJobGate);
    }

    @Test
    void skippedInstallOnResourceUnderChangeControlIsAConflict() throws Exception {
        doThrow(new ResourceUnderChangeControlException("under change control")).when(resourceJobGuard).check(any());

        mockMvc.perform(put("/resources/" + resourceId + "/capabilities").with(csrf())
                .param("capabilityId", capabilityId.toString()).param("fullPathOwnerGroupId", "/users/u")
                .param("skipInstall", "true").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict());
        verifyNoInteractions(capabilityJobService);
    }

    @Test
    void installForForeignOwnerGroupIsForbidden() throws Exception {
        installCapability("/users/someone-else").andExpect(status().isForbidden());
        verifyNoInteractions(capabilityJobService);
    }

    @Test
    void installOnInaccessibleResourceIsNotFoundBeforeTheGuardAnswers() throws Exception {
        resourceAccess(false);

        installCapability().andExpect(status().isNotFound());
        verifyNoInteractions(capabilityJobService, resourceJobGuard);
    }

    @Test
    void uninstallOnInaccessibleResourceIsNotFoundBeforeTheGuardAnswers() throws Exception {
        resourceAccess(false);

        uninstallCapability().andExpect(status().isNotFound());
        verifyNoInteractions(capabilityJobService, resourceJobGuard);
    }

    @Test
    void uninstallOnAccessibleResourceIsAccepted() throws Exception {
        uninstallCapability().andExpect(status().isOk());
        verify(resourceJobGuard).needsApproval(ResourceOperation.of(ResourceJobKind.CAPABILITY_UNINSTALL, resourceId));
        verify(capabilityJobService).uninstallCapability(any(), eq(resourceId), eq(capabilityId));
    }

    @Test
    void jobsOfInaccessibleResourceAreNotShown() throws Exception {
        resourceAccess(false);

        mockMvc.perform(get("/resources/" + resourceId + "/capabilities/jobs")).andExpect(status().isNotFound());
        verifyNoInteractions(capabilityJobService);
    }

    @Test
    void jobsOfAccessibleResourceAreShown() throws Exception {
        mockMvc.perform(get("/resources/" + resourceId + "/capabilities/jobs")).andExpect(status().isOk());
        verify(capabilityJobService).getCapabilityJobsOfResource(resourceId);
    }

    private org.springframework.test.web.servlet.ResultActions uninstallCapability() throws Exception {
        return mockMvc.perform(delete("/resources/" + resourceId + "/capabilities")
                .with(csrf())
                .param("capabilityId", capabilityId.toString()));
    }

    @Test
    void installAndUninstallWaitForTheWindow() throws Exception {
        waits();

        installCapability().andExpect(status().isAccepted());
        uninstallCapability().andExpect(status().isAccepted());

        verifyNoInteractions(capabilityJobService);
    }

    @Test
    void skippedInstallDoesNotWait() throws Exception {
        waits();

        mockMvc.perform(put("/resources/" + resourceId + "/capabilities").with(csrf())
                .param("capabilityId", capabilityId.toString())
                .param("fullPathOwnerGroupId", "/users/u")
                .param("skipInstall", "true")
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());

        verify(capabilityJobService).initCapabilityJob(any(), eq(resourceId), eq(capabilityId), eq(true), anyMap(),
                eq(false), anyString());
    }
}
