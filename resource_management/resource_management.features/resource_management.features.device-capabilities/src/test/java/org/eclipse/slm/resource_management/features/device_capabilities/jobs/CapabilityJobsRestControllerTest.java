package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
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
        verify(resourceJobGuard).check(ResourceOperation.of(ResourceJobKind.CAPABILITY_INSTALL, resourceId));
    }

    @Test
    void installOnResourceUnderChangeControlIsAConflictAndStartsNoJob() throws Exception {
        doThrow(new ResourceUnderChangeControlException("under change control"))
                .when(resourceJobGuard).check(any());

        installCapability().andExpect(status().isConflict());
        verifyNoInteractions(capabilityJobService);
    }

    @Test
    void installForForeignOwnerGroupIsForbidden() throws Exception {
        installCapability("/users/someone-else").andExpect(status().isForbidden());
        verifyNoInteractions(capabilityJobService);
    }
}
