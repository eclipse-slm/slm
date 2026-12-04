package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.*;
import org.eclipse.slm.ansible_service.service.app.persistence.*;
import org.eclipse.slm.ansible_service.service.app.security.CallerVerifier;
import org.eclipse.slm.ansible_service.service.app.security.JobAccessGuard;
import org.eclipse.slm.ansible_service.service.app.security.JobIdentity;
import org.eclipse.slm.common.parent.service.config.JacksonConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.ErrorResponseException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class JobRestControllerTest {

    private static final String ISSUER = "https://kc/realms/slm";
    private static final String OTHER_ISSUER = "https://kc/realms/other";

    JobService jobService = mock(JobService.class);
    AnsibleJobRepository jobs = mock(AnsibleJobRepository.class);
    JobEventRepository events = mock(JobEventRepository.class);
    JobLogChunkRepository logs = mock(JobLogChunkRepository.class);
    CallerVerifier callerVerifier = mock(CallerVerifier.class);
    LogStreamHub hub = spy(new LogStreamHub());
    JobRestController controller;

    private void authenticate(String sub, String... roles) {
        authenticateWithIssuer(ISSUER, sub, roles);
    }

    private void authenticateWithIssuer(String issuer, String sub, String... roles) {
        var jwt = Jwt.withTokenValue("tok").header("alg", "none").claim("sub", sub).claim("iss", issuer)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        var authorities = Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, authorities));
    }

    private void authenticateNonJwt() {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("alice", null, "ROLE_slm-admin"));
    }

    private AnsibleJobEntity job(String owner) {
        return job(owner, ISSUER, AnsibleJobStatus.RUNNING);
    }

    private AnsibleJobEntity job(String owner, String issuer, AnsibleJobStatus status) {
        var job = new AnsibleJobEntity();
        job.setId(UUID.randomUUID());
        job.setOwnerIssuer(issuer);
        job.setOwner(owner);
        job.setStatus(status);
        job.setRepo("r"); job.setRef("main"); job.setPlaybook("p.yml"); job.setImage("ee");
        job.setCreatedAt(Instant.now());
        return job;
    }

    private AnsibleJobEntity copyWithStatus(AnsibleJobEntity job, AnsibleJobStatus status) {
        var copy = job(job.getOwner(), job.getOwnerIssuer(), status);
        copy.setId(job.getId());
        return copy;
    }

    private static AnsibleJobCreateRequest emptyRequest() {
        return new AnsibleJobCreateRequest(null, null, null, null, null, null);
    }

    @BeforeEach
    void setUp() {
        controller = new JobRestController(jobService, jobs, events, logs, callerVerifier, new JobAccessGuard("slm-admin"), hub);
    }

    private MockMvc mvc() {
        // same Jackson defaults as the auto-configured mapper of the service; the builder variant of the converter
        // adds the ProblemDetail mixin like Spring Boot does; the String converter (registered before Jackson, as in
        // Spring Boot) writes the plain-text log endpoint
        var converter = new JacksonJsonHttpMessageConverter(
                JacksonConfig.applyJackson2CompatibleDefaults(JsonMapper.builder()));
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new JobRestExceptionHandler())
                .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8), converter).build();
    }

    private static final String CREATE_BODY = "{\"action\":{\"repo\":\"https://git/r.git\",\"ref\":\"main\","
            + "\"playbook\":\"p.yml\"}}";

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // --- create ---

    @Test
    void createReturns202ForVerifiedCaller() {
        authenticate("alice");
        var created = job("alice");
        var identity = new JobIdentity("alice", ISSUER, "tok", false);
        when(callerVerifier.verify(any(), eq("Bearer svc"))).thenReturn(identity);
        when(jobService.create(any(), eq(identity))).thenReturn(created);

        var response = controller.createJob("Bearer svc", emptyRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(202);
        assertThat(response.getBody().id()).isEqualTo(created.getId());
    }

    @Test
    void createReturns403ForUnknownCaller() {
        authenticate("alice");
        when(callerVerifier.verify(any(), any())).thenThrow(new CallerVerifier.CallerNotAllowedException("no"));

        var response = controller.createJob(null, emptyRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        verifyNoInteractions(jobService);
    }

    @Test
    void createReturns400ForInvalidRequest() {
        authenticate("alice");
        when(callerVerifier.verify(any(), any())).thenReturn(new JobIdentity("alice", ISSUER, "tok", false));
        when(jobService.create(any(), any())).thenThrow(new IllegalArgumentException("action is required"));

        assertThatThrownBy(() -> controller.createJob("Bearer svc", emptyRequest()))
                .isInstanceOfSatisfying(ErrorResponseException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(400);
                    assertThat(e.getBody().getDetail()).isEqualTo("action is required");
                });
    }

    @Test
    void createReturns400ProblemDetailOverHttp() throws Exception {
        authenticate("alice");
        when(callerVerifier.verify(any(), any())).thenReturn(new JobIdentity("alice", ISSUER, "tok", false));
        when(jobService.create(any(), any())).thenThrow(new IllegalArgumentException("action.playbook is invalid"));

        mvc().perform(post("/jobs").header("X-Slm-Service-Authorization", "Bearer svc")
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("action.playbook is invalid"))
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));
    }

    @Test
    void createReturns503WhenQueueIsFull() {
        authenticate("alice");
        when(callerVerifier.verify(any(), any())).thenReturn(new JobIdentity("alice", ISSUER, "tok", false));
        when(jobService.create(any(), any())).thenThrow(new JobQueueFullException(UUID.randomUUID()));

        assertThatThrownBy(() -> controller.createJob("Bearer svc", emptyRequest()))
                .isInstanceOfSatisfying(ErrorResponseException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
    }

    @Test
    void createReturns503ProblemDetailWithRetryAfterOverHttp() throws Exception {
        authenticate("alice");
        when(callerVerifier.verify(any(), any())).thenReturn(new JobIdentity("alice", ISSUER, "tok", false));
        when(jobService.create(any(), any())).thenThrow(new JobQueueFullException(UUID.randomUUID()));

        mvc().perform(post("/jobs").header("X-Slm-Service-Authorization", "Bearer svc")
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.detail").value("Job queue full"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "RESOURCE_NOT_FOUND, 404",
            "INVALID_REQUEST, 400",
            "SECRET_ACCESS_DENIED, 403",
            "AUTHORIZATION_FAILED, 403",
            "DEPENDENCY_UNAVAILABLE, 503",
            "INTERNAL_ERROR, 500",
            "TOKEN_ACCESS_NOT_SUPPORTED, 400",
            "REPO_CLONE_FAILED, 500",
            "IMAGE_PULL_FAILED, 500",
            "IMAGE_NOT_ALLOWED, 500",
            "PLAYBOOK_FAILED, 500",
            "SERVICE_RESTARTED, 500"
    })
    void rejectedJobIsMappedToStatusWithErrorCodeOverHttp(AnsibleJobErrorCode code, int status) throws Exception {
        authenticate("alice");
        when(callerVerifier.verify(any(), any())).thenReturn(new JobIdentity("alice", ISSUER, "tok", false));
        when(jobService.create(any(), any())).thenThrow(new JobRejectedException(code, "Rejected: " + code));

        var result = mvc().perform(post("/jobs").header("X-Slm-Service-Authorization", "Bearer svc")
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.detail").value("Rejected: " + code))
                .andExpect(jsonPath("$.errorCode").value(code.name()))
                .andReturn();

        if (status == 503) {
            assertThat(result.getResponse().getHeader("Retry-After")).isEqualTo("30");
        } else {
            assertThat(result.getResponse().getHeader("Retry-After")).isNull();
        }
    }

    @Test
    void everyErrorCodeHasAnHttpStatus() {
        for (var code : AnsibleJobErrorCode.values()) {
            assertThat(JobRestExceptionHandler.httpStatus(code).is4xxClientError()
                    || JobRestExceptionHandler.httpStatus(code).is5xxServerError()).as(code.name()).isTrue();
        }
    }

    @Test
    void rejectedJobIsNotCaughtAsIllegalArgument() {
        authenticate("alice");
        when(callerVerifier.verify(any(), any())).thenReturn(new JobIdentity("alice", ISSUER, "tok", false));
        when(jobService.create(any(), any()))
                .thenThrow(new JobRejectedException(AnsibleJobErrorCode.RESOURCE_NOT_FOUND, "gone"));

        assertThatThrownBy(() -> controller.createJob("Bearer svc", emptyRequest()))
                .isInstanceOf(JobRejectedException.class);
    }

    @Test
    void createReturns403WithoutBodyOverHttp() throws Exception {
        authenticate("alice");
        when(callerVerifier.verify(any(), any())).thenThrow(new CallerVerifier.CallerNotAllowedException("no"));

        mvc().perform(post("/jobs").contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
                .andExpect(status().isForbidden())
                .andExpect(content().string(""));
    }

    // --- non-JWT authentication ---

    @Test
    void nonJwtAuthenticationIsForbiddenEverywhere() {
        authenticateNonJwt();
        var job = job("alice");
        when(jobs.findById(job.getId())).thenReturn(Optional.of(job));

        assertThat(controller.createJob("Bearer svc", emptyRequest()).getStatusCode().value()).isEqualTo(403);
        assertThat(controller.getJob(job.getId()).getStatusCode().value()).isEqualTo(403);
        assertThat(controller.getJobLogs(job.getId()).getStatusCode().value()).isEqualTo(403);
        assertThat(controller.getJobEvents(job.getId()).getStatusCode().value()).isEqualTo(403);
        assertThat(controller.cancelJob(job.getId()).getStatusCode().value()).isEqualTo(403);
        assertThat(controller.streamJobLogs(job.getId()).getStatusCode().value()).isEqualTo(403);
        assertThatThrownBy(() -> controller.getJobs(null, null, null, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(callerVerifier, jobService);
    }

    @Test
    void missingAuthenticationIsForbidden() {
        SecurityContextHolder.clearContext();

        assertThat(controller.getJob(UUID.randomUUID()).getStatusCode().value()).isEqualTo(403);
    }

    // --- read access ---

    @Test
    void foreignJobIsNotFoundForNonAdmin() {
        authenticate("alice");
        var foreign = job("bob");
        when(jobs.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThat(controller.getJob(foreign.getId()).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.getJobLogs(foreign.getId()).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.getJobEvents(foreign.getId()).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.cancelJob(foreign.getId()).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.streamJobLogs(foreign.getId()).getStatusCode().value()).isEqualTo(404);
        verify(jobService, never()).cancel(any());
    }

    @Test
    void unknownJobIsNotFound() {
        authenticate("alice");
        var id = UUID.randomUUID();
        when(jobs.findById(id)).thenReturn(Optional.empty());

        assertThat(controller.getJob(id).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void adminSeesForeignJob() {
        authenticate("root", "ROLE_slm-admin");
        var foreign = job("bob");
        when(jobs.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThat(controller.getJob(foreign.getId()).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void adminOfOtherIssuerGets404ForForeignJob() {
        authenticate("root", "ROLE_slm-admin");
        var foreign = job("bob", OTHER_ISSUER, AnsibleJobStatus.RUNNING);
        when(jobs.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThat(controller.getJob(foreign.getId()).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.cancelJob(foreign.getId()).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void sameSubjectOfOtherIssuerGets404() {
        authenticate("alice");
        var foreign = job("alice", OTHER_ISSUER, AnsibleJobStatus.RUNNING);
        when(jobs.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThat(controller.getJob(foreign.getId()).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void listPassesSubjectIssuerAndAdminFlagAndFilters() {
        authenticate("root", "ROLE_slm-admin");
        var resourceId = UUID.randomUUID();
        var match = job("bob");
        // the resource is not the first one of the job: a job matches if it has the resource among its resources
        match.setResourceIds(List.of(UUID.randomUUID(), resourceId));
        var otherResource = job("bob");
        otherResource.setResourceIds(List.of(UUID.randomUUID()));
        var noResources = job("bob");
        var otherStatus = job("bob", ISSUER, AnsibleJobStatus.FAILED);
        otherStatus.setResourceIds(List.of(resourceId));
        when(jobService.list("root", ISSUER, true)).thenReturn(List.of(match, otherResource, noResources, otherStatus));

        var result = controller.getJobs(resourceId, AnsibleJobStatus.RUNNING, null, null);

        assertThat(result).extracting(AnsibleJobDTO::id).containsExactly(match.getId());
        assertThat(result.get(0).resourceIds()).hasSize(2).contains(resourceId);
    }

    @Test
    void listNormalizesIssuerWithTrailingSlash() {
        authenticateWithIssuer(ISSUER + "/", "alice");
        when(jobService.list("alice", ISSUER, false)).thenReturn(List.of(job("alice")));

        assertThat(controller.getJobs(null, null, null, null)).hasSize(1);
        verify(jobService).list("alice", ISSUER, false);
    }

    @Test
    void ownJobIsAccessibleWithTrailingSlashIssuer() {
        authenticateWithIssuer(ISSUER + "/", "alice");
        var own = job("alice");
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));

        assertThat(controller.getJob(own.getId()).getStatusCode().value()).isEqualTo(200);
        assertThat(controller.getJobEvents(own.getId()).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void adminFiltersByUserAndSince() {
        authenticate("root", "ROLE_slm-admin");
        var since = Instant.parse("2026-01-02T00:00:00Z");
        var old = job("bob");
        old.setCreatedAt(since.minusSeconds(1));
        var fresh = job("bob");
        fresh.setCreatedAt(since);
        var other = job("carol");
        other.setCreatedAt(since.plusSeconds(5));
        when(jobService.list("root", ISSUER, true)).thenReturn(List.of(old, fresh, other));

        assertThat(controller.getJobs(null, null, "bob", since)).extracting(AnsibleJobDTO::id)
                .containsExactly(fresh.getId());
        assertThat(controller.getJobs(null, null, "bob", null)).hasSize(2);
        assertThat(controller.getJobs(null, null, null, since)).hasSize(2);
    }

    @Test
    void nonAdminIgnoresUserFilter() {
        authenticate("alice");
        var own = job("alice");
        when(jobService.list("alice", ISSUER, false)).thenReturn(List.of(own));

        assertThat(controller.getJobs(null, null, "bob", null)).extracting(AnsibleJobDTO::id)
                .containsExactly(own.getId());
    }

    @Test
    void listParsesUserAndSinceQueryParameters() throws Exception {
        authenticate("root", "ROLE_slm-admin");
        var fresh = job("bob");
        fresh.setCreatedAt(Instant.parse("2026-01-02T00:00:00Z"));
        var old = job("bob");
        old.setCreatedAt(Instant.parse("2025-01-02T00:00:00Z"));
        when(jobService.list("root", ISSUER, true)).thenReturn(List.of(fresh, old));

        mvc().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/jobs").accept(MediaType.APPLICATION_JSON)
                        .param("user", "bob").param("since", "2026-01-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(fresh.getId().toString()));
    }

    @Test
    void listForNonAdmin() {
        authenticate("alice");
        when(jobService.list("alice", ISSUER, false)).thenReturn(List.of(job("alice")));

        assertThat(controller.getJobs(null, null, null, null)).hasSize(1);
        verify(jobService).list("alice", ISSUER, false);
    }

    @Test
    void logsAreConcatenated() {
        authenticate("alice");
        var own = job("alice");
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));
        when(logs.findByJobIdOrderBySequenceAsc(own.getId())).thenReturn(List.of(
                new JobLogChunkEntity(own.getId(), 1, "a\n"), new JobLogChunkEntity(own.getId(), 2, "b\n")));

        assertThat(controller.getJobLogs(own.getId()).getBody()).isEqualTo("a\nb\n");
    }

    @Test
    void logsOfAJobWithLogAvailableHaveNoPurgeHeaders() {
        authenticate("alice");
        var own = job("alice");
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));

        var response = controller.getJobLogs(own.getId());

        assertThat(response.getHeaders().containsHeader(org.eclipse.slm.ansible_service.api.AnsibleJobsRestApiConfig.LOGS_PURGED_AT_HEADER)).isFalse();
        assertThat(response.getBody()).isEmpty();
    }

    @Test
    void purgedLogIsAnsweredWithEmptyBodyAndPurgeHeaders() throws Exception {
        authenticate("alice");
        var own = job("alice", ISSUER, AnsibleJobStatus.SUCCESSFUL);
        var purgedAt = Instant.parse("2026-03-04T03:45:00Z");
        own.setFinishedAt(Instant.parse("2025-12-01T10:00:00Z"));
        own.setLogsPurgedAt(purgedAt);
        own.setLogRetentionDays(90L);
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));

        mvc().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/jobs/" + own.getId() + "/logs"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Slm-Logs-Purged-At", "2026-03-04T03:45:00Z"))
                .andExpect(header().string("X-Slm-Log-Retention-Days", "90"))
                .andExpect(content().string(""));
        verify(logs, never()).findByJobIdOrderBySequenceAsc(any());
    }

    @Test
    void jobDtoCarriesLogPurgeInformation() throws Exception {
        authenticate("alice");
        var own = job("alice", ISSUER, AnsibleJobStatus.FAILED);
        own.setLogsPurgedAt(Instant.parse("2026-03-04T03:45:00Z"));
        own.setLogRetentionDays(30L);
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));

        mvc().perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/jobs/" + own.getId())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.logsPurgedAt").exists())
                .andExpect(jsonPath("$.logRetentionDays").value(30));
        var notPurged = job("alice");
        when(jobs.findById(notPurged.getId())).thenReturn(Optional.of(notPurged));
        assertThat(controller.getJob(notPurged.getId()).getBody().logsPurgedAt()).isNull();
    }

    // --- cancel ---

    @Test
    void cancelOfRunningJobDelegates() {
        authenticate("alice");
        var own = job("alice");
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));
        when(jobService.cancel(own)).thenReturn(true);

        assertThat(controller.cancelJob(own.getId()).getStatusCode().value()).isEqualTo(202);
    }

    @Test
    void cancelOfPendingJobIsAccepted() {
        authenticate("alice");
        var own = job("alice", ISSUER, AnsibleJobStatus.PENDING);
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));
        when(jobService.cancel(own)).thenReturn(true);

        assertThat(controller.cancelJob(own.getId()).getStatusCode().value()).isEqualTo(202);
        verify(jobService).cancel(own);
    }

    @Test
    void cancelOfFinalJobIsConflict() {
        authenticate("alice");
        var own = job("alice", ISSUER, AnsibleJobStatus.SUCCESSFUL);
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));
        when(jobService.cancel(own)).thenReturn(false);

        assertThatThrownBy(() -> controller.cancelJob(own.getId()))
                .isInstanceOfSatisfying(ErrorResponseException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getBody().getDetail()).isEqualTo("Job already finished");
                });
        verify(jobService, never()).cancel(any());
    }

    @Test
    void cancelOfJobNotRunningOnThisInstanceIsConflictOverHttp() throws Exception {
        authenticate("alice");
        var own = job("alice");
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));
        when(jobService.cancel(own)).thenReturn(false);

        mvc().perform(post("/jobs/{id}/cancel", own.getId()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Job is not running on this instance"));
    }

    @Test
    void cancelOfFinalJobIsConflictOverHttp() throws Exception {
        authenticate("alice");
        var own = job("alice", ISSUER, AnsibleJobStatus.CANCELED);
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));

        mvc().perform(post("/jobs/{id}/cancel", own.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Job already finished"));
    }

    // --- SSE ---

    @Test
    void streamOfRunningJobSubscribesWithoutCompleting() {
        authenticate("alice");
        var own = job("alice");
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));

        var response = controller.streamJobLogs(own.getId());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isNotNull();
        verify(hub).subscribe(own.getId());
        verify(hub, never()).complete(any(), any());
    }

    @Test
    void streamOfFinalJobCompletesWithStatus() {
        authenticate("alice");
        var own = job("alice", ISSUER, AnsibleJobStatus.FAILED);
        when(jobs.findById(own.getId())).thenReturn(Optional.of(own));

        var response = controller.streamJobLogs(own.getId());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var order = inOrder(hub);
        order.verify(hub).subscribe(own.getId());
        order.verify(hub).complete(own.getId(), "FAILED");
    }

    @Test
    void streamRereadsStatusAfterSubscribe() {
        authenticate("alice");
        var running = job("alice");
        var finished = copyWithStatus(running, AnsibleJobStatus.SUCCESSFUL);
        when(jobs.findById(running.getId())).thenReturn(Optional.of(running), Optional.of(finished));

        var response = controller.streamJobLogs(running.getId());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var order = inOrder(hub, jobs);
        order.verify(jobs).findById(running.getId());
        order.verify(hub).subscribe(running.getId());
        order.verify(jobs).findById(running.getId());
        order.verify(hub).complete(running.getId(), "SUCCESSFUL");
    }
}
