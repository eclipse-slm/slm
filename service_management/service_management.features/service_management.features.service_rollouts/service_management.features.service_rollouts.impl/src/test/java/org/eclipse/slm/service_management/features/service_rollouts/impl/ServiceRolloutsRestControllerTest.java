package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ServiceRolloutsRestControllerTest {

    private RolloutTestFixture f;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        f = new RolloutTestFixture(2);
        mvc = MockMvcBuilders.standaloneSetup(new ServiceRolloutsRestController(f.handler)).build();
        SecurityContextHolder.getContext().setAuthentication(f.jwt(RolloutTestFixture.CREATOR, false));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private String body(String mode, UUID target) {
        return "{\"serviceOfferingId\":\"" + f.offering.getId() + "\",\"mode\":\"" + mode + "\""
                + (target == null ? "" : ",\"targetServiceOfferingVersionId\":\"" + target + "\"")
                + ",\"maxParallel\":2}";
    }

    @Test
    void previewCreateGetAndControl() throws Exception {
        mvc.perform(post("/services/rollouts/preview").contentType(MediaType.APPLICATION_JSON)
                        .content(body("UPDATE_TO_VERSION", f.v2.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andExpect(jsonPath("$.maxParallel").value(2))
                .andExpect(jsonPath("$.targets.length()").value(2))
                .andExpect(jsonPath("$.targets[0].toVersion").value("2.0.0"));

        var created = mvc.perform(post("/services/rollouts").contentType(MediaType.APPLICATION_JSON)
                        .content(body("UPDATE_TO_VERSION", f.v2.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andExpect(jsonPath("$.changeRequestId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String id = com.jayway.jsonpath.JsonPath.read(created, "$.id");

        mvc.perform(get("/services/rollouts/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
        mvc.perform(post("/services/rollouts/" + id + "/pause")).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"));
        mvc.perform(post("/services/rollouts/" + id + "/resume")).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PENDING"));
        mvc.perform(post("/services/rollouts/" + id + "/cancel")).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELLED"));
        mvc.perform(get("/services/rollouts/" + UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void listIsPaged() throws Exception {
        when(f.rolloutRepository.findVisible(any(), any(), any(), any())).thenReturn(Page.empty());
        mvc.perform(get("/services/rollouts").param("page", "2").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(5))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/services/rollouts").param("size", "1000")).andExpect(status().isBadRequest());
    }

    @Test
    void invalidRequestIsBadRequest() throws Exception {
        mvc.perform(post("/services/rollouts").contentType(MediaType.APPLICATION_JSON)
                        .content(body("UPDATE_TO_VERSION", null)))
                .andExpect(status().isBadRequest());
    }
}
