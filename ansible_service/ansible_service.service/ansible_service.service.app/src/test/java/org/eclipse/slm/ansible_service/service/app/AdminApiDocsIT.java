package org.eclipse.slm.ansible_service.service.app;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** OpenAPI documentation and the admin endpoints with the real security filter chain. */
class AdminApiDocsIT extends AbstractApplicationIT {

    @Autowired MockMvc mockMvc;

    @Test
    void apiDocsAreAvailableWithoutAuthenticationAndContainAdminEndpoints() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/admin/status']").exists())
                .andExpect(jsonPath("$.paths['/admin/images']").exists())
                .andExpect(jsonPath("$.paths['/admin/images/pull']").exists())
                .andExpect(jsonPath("$.paths['/jobs'].get.parameters[?(@.name=='user')]").exists())
                .andExpect(jsonPath("$.paths['/jobs'].get.parameters[?(@.name=='since')]").exists());
    }

    @Test
    void swaggerUiIsAvailableWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    @Test
    void adminEndpointsNeedAuthenticationAndAdminRole() throws Exception {
        mockMvc.perform(get("/admin/status")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/admin/status").with(jwt().jwt(j -> j.claim("iss", "https://kc/realms/slm"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/status").with(jwt().jwt(j -> j.claim("iss", "https://kc/realms/slm"))
                        .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_slm-admin"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.config.parallelism").value(2));
    }
}
