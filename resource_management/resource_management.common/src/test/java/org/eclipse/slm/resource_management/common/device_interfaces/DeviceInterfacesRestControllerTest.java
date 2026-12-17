package org.eclipse.slm.resource_management.common.device_interfaces;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeviceInterfacesRestControllerTest {

    private final UUID resourceId = UUID.randomUUID();
    private final DeviceInterfaceService service = mock(DeviceInterfaceService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").claim("sub", "u").claim("realm_access", Map.of("roles", List.of()))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        mvc = MockMvcBuilders.standaloneSetup(new DeviceInterfacesRestController(service)).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private String url(String name) {
        return "/resources/" + resourceId + "/interfaces/" + name;
    }

    @Test
    void savesAnInterfaceWithDataPoints() throws Exception {
        when(service.put(eq(resourceId), any(), any(UserContext.class))).thenAnswer(i -> i.getArgument(1));

        mvc.perform(put(url("opcua")).contentType(MediaType.APPLICATION_JSON).content("""
                        {"protocol":"opcua","port":4840,
                         "dataPoints":[{"name":"level","address":"ns=2;s=Demo.Level","valueType":"number","unit":"m"}]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("opcua"))
                .andExpect(jsonPath("$.dataPoints[0].address").value("ns=2;s=Demo.Level"));
    }

    @Test
    void rejectsUnknownFieldsInsteadOfDroppingThem() throws Exception {
        mvc.perform(put(url("opcua")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"protocol\":\"opcua\",\"port\":4840,\"data_points\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isNotEmpty());
        mvc.perform(put("/resources/" + resourceId + "/interfaces").contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"name\":\"a\",\"protocol\":\"tcp\",\"port\":1,\"datapoints\":[]}]"))
                .andExpect(status().isBadRequest());
        verify(service, never()).put(any(), any(), any());
        verify(service, never()).replaceAll(any(), any(), any());
    }

    @Test
    void rejectsANameThatDiffersFromThePath() throws Exception {
        mvc.perform(put(url("opcua")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"other\",\"protocol\":\"opcua\",\"port\":1}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anUnknownResourceIs404() throws Exception {
        when(service.put(eq(resourceId), any(), any(UserContext.class))).thenThrow(new ResourceNotFoundException(resourceId));

        mvc.perform(put(url("opcua")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"protocol\":\"opcua\",\"port\":4840}"))
                .andExpect(status().isNotFound());
    }
}
