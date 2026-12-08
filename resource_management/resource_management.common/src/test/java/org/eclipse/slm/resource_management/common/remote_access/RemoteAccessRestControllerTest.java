package org.eclipse.slm.resource_management.common.remote_access;

import com.c4_soft.springaddons.security.oauth2.test.annotations.Claims;
import com.c4_soft.springaddons.security.oauth2.test.annotations.OpenIdClaims;
import com.c4_soft.springaddons.security.oauth2.test.annotations.StringArrayClaim;
import com.c4_soft.springaddons.security.oauth2.test.annotations.WithMockJwtAuth;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RemoteAccessRestController.class)
@ContextConfiguration(classes = { RemoteAccessRestController.class })
@AutoConfigureMockMvc(addFilters = false)
@WithMockJwtAuth(claims = @OpenIdClaims(iss = "https://localhost/auth/realms/vfk", preferredUsername = "testUser123",
        otherClaims = @Claims(stringArrayClaims = @StringArrayClaim(name = "groups", value = { "/users/u" }))))
@ActiveProfiles("test")
class RemoteAccessRestControllerTest {

    private final UUID resourceId = UUID.randomUUID();
    private final UUID remoteAccessId = UUID.randomUUID();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RemoteAccessManager remoteAccessManager;

    @MockitoBean
    private AccessControlService accessControlService;

    private void access(String objectType, UUID objectId, boolean granted) {
        when(accessControlService.hasAccess(eq(objectType), eq(objectId), any())).thenReturn(granted);
    }

    private String path() {
        return "/resources/" + resourceId + "/remote-access";
    }

    @Test
    void remoteAccessCannotBeAddedToInaccessibleResource() throws Exception {
        access(AccessControlObjectType.RESOURCE, resourceId, false);

        mockMvc.perform(post(path()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":\"" + UUID.randomUUID() + "\",\"connectionType\":\"ssh\","
                                + "\"username\":null,\"connectionPort\":22,\"fullPathOwnerGroupId\":\"/users/u\"}"))
                .andExpect(status().isNotFound());

        verifyNoInteractions(remoteAccessManager);
    }

    @Test
    void inaccessibleRemoteAccessIsNotRead() throws Exception {
        access(AccessControlObjectType.REMOTE_ACCESS, remoteAccessId, false);

        mockMvc.perform(get(path() + "/" + remoteAccessId)).andExpect(status().isNotFound());

        verifyNoInteractions(remoteAccessManager);
    }

    @Test
    void inaccessibleRemoteAccessIsNotDeleted() throws Exception {
        access(AccessControlObjectType.REMOTE_ACCESS, remoteAccessId, false);

        mockMvc.perform(delete(path() + "/" + remoteAccessId).with(csrf())).andExpect(status().isNotFound());

        verifyNoInteractions(remoteAccessManager);
    }

    @Test
    void accessibleRemoteAccessIsDeleted() throws Exception {
        access(AccessControlObjectType.REMOTE_ACCESS, remoteAccessId, true);

        mockMvc.perform(delete(path() + "/" + remoteAccessId).with(csrf())).andExpect(status().isOk());

        verify(remoteAccessManager).deleteRemoteAccessById(eq(resourceId), eq(remoteAccessId), anyString(), anyBoolean());
    }
}
