package org.eclipse.slm.ansible_service.service.app;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP layer of {@code /jobs} with the real security filter chain, argument binding and message conversion. The
 * resource server cannot validate real tokens here (the Keycloak registration is mocked without issuers), so
 * authenticated requests use the {@code jwt()} post-processor, which places a {@code JwtAuthenticationToken} in the
 * security context; requests without it go through the real chain and are rejected with 401.
 */
class JobRestControllerHttpIT extends AbstractApplicationIT {

    private static final String ISSUER = "https://kc/realms/slm";
    private static final String CREATE_BODY = "{\"action\":{\"repo\":\"https://git.example/r.git\",\"ref\":\"main\","
            + "\"playbook\":\"site.yml\"}}";

    @Autowired MockMvc mockMvc;
    @Autowired AnsibleJobRepository jobs;

    private final List<UUID> created = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        jobs.deleteAllById(created);
    }

    private static RequestPostProcessor user(String issuer, String subject) {
        return jwt().jwt(j -> j.claim("iss", issuer).subject(subject));
    }

    private AnsibleJobEntity storedJob(String owner, AnsibleJobStatus status) {
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setOwnerIssuer(ISSUER);
        job.setOwner(owner);
        job.setStatus(status);
        job.setRepo("https://git.example/r.git");
        job.setRef("main");
        job.setPlaybook("site.yml");
        job.setImage("quay.io/ansible/awx-ee:24.6.1");
        job.setCreatedAt(Instant.now());
        if (status.isFinal()) {
            job.setFinishedAt(Instant.now());
        }
        created.add(job.getId());
        return jobs.save(job);
    }

    @Test
    void createWithoutServiceAuthorizationHeaderIsForbiddenNotBadRequest() throws Exception {
        mockMvc.perform(post("/jobs").with(user(ISSUER, "alice"))
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    void createWithInvalidServiceAuthorizationIsForbidden() throws Exception {
        mockMvc.perform(post("/jobs").with(user(ISSUER, "alice"))
                        .header("X-Slm-Service-Authorization", "Bearer not-a-jwt")
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    void createWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(post("/jobs").contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownJobsAreListedAndReadableWithTrailingSlashIssuer() throws Exception {
        var job = storedJob("alice", AnsibleJobStatus.SUCCESSFUL);

        mockMvc.perform(get("/jobs").with(user(ISSUER + "/", "alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + job.getId() + "')]").exists());
        mockMvc.perform(get("/jobs/{id}", job.getId()).with(user(ISSUER + "/", "alice")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(job.getId().toString()));
    }

    @Test
    void foreignJobIsNotFound() throws Exception {
        var job = storedJob("bob", AnsibleJobStatus.SUCCESSFUL);

        mockMvc.perform(get("/jobs/{id}", job.getId()).with(user(ISSUER, "alice")))
                .andExpect(status().isNotFound());
    }

    @Test
    void cancelOfFinishedJobIsConflictWithProblemDetail() throws Exception {
        var job = storedJob("alice", AnsibleJobStatus.SUCCESSFUL);

        mockMvc.perform(post("/jobs/{id}/cancel", job.getId()).with(user(ISSUER, "alice")))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Job already finished"));
    }

    @Test
    void logStreamProducesEventStream() throws Exception {
        var job = storedJob("alice", AnsibleJobStatus.FAILED);

        var result = mockMvc.perform(get("/jobs/{id}/logs/stream", job.getId()).with(user(ISSUER, "alice"))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();

        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()))
                .satisfies(type -> assertThat(type.isCompatibleWith(MediaType.TEXT_EVENT_STREAM)).isTrue());
        // the job is final: the stream carries the final status event (sent asynchronously by the hub) and is closed
        var deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        while (!result.getResponse().getContentAsString().contains("event:status") && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(result.getResponse().getContentAsString()).contains("event:status").contains("FAILED");
    }

    @Test
    void logStreamWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/jobs/{id}/logs/stream", UUID.randomUUID()).accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized());
    }
}
