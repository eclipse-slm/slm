package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.InstanceProvenanceAccess;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.OCCURRED_AT;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.serviceAccountToken;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.userTokenWithoutDeviceRole;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeviceAuditEventsRestControllerTest {

    private final UUID serviceInstanceId = UUID.randomUUID();
    private DeviceAuditEventJpaRepository repository;
    private ServiceInstancePersistence serviceInstancePersistence;
    private DeviceAuditEventProperties properties;
    private MockMvc mockMvc;
    private DeviceAuditEventHandler handler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(DeviceAuditEventJpaRepository.class);
        serviceInstancePersistence = mock(ServiceInstancePersistence.class);
        ObjectProvider<ChangeLogService> changeLogServiceProvider = mock(ObjectProvider.class);
        properties = new DeviceAuditEventProperties();
        var provenanceAccess = mock(InstanceProvenanceAccess.class);
        handler = new DeviceAuditEventHandler(repository, serviceInstancePersistence, provenanceAccess,
                mock(org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository.class),
                new DeviceAuditEventValidator(properties), properties, changeLogServiceProvider,
                mock(DeviceEventChangeRequests.class));
        mockMvc = MockMvcBuilders.standaloneSetup(new DeviceAuditEventsRestController(handler))
                .setControllerAdvice(new DeviceAuditEventBodyLimit(properties)).build();

        when(serviceInstancePersistence.getById(eq(serviceInstanceId), any(UserContext.class)))
                .thenReturn(Optional.of(mock(ServiceInstance.class)));
        when(serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId))
                .thenReturn(Optional.of(mock(ServiceInstance.class)));
        when(repository.findById(any())).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        // the instance's own client, without any group
        SecurityContextHolder.getContext().setAuthentication(serviceAccountToken(
                ServiceInstanceClientCredentialsIssuer.clientId(serviceInstanceId), List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private String path() {
        return "/services/instances/" + serviceInstanceId + "/audit-events";
    }

    @Test
    void acceptsAValidBatch() throws Exception {
        var eventId = UUID.randomUUID();
        var body = """
                [{"eventId":"%s","occurredAt":"%s","source":"edge-guard@host-1",
                  "actor":"agent-7","action":"CHANGE_BLOCKED","policyId":"p","policyVersion":"1","policyHash":"h",
                  "summary":"blocked","details":{"rule":"max-cpu","limit":80},"sequence":12}]
                """.formatted(eventId, OCCURRED_AT);

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted[0]").value(eventId.toString()))
                .andExpect(jsonPath("$.duplicates", hasSize(0)));
    }

    @Test
    void rejectsAnInvalidBatchWithErrorsPerEvent() throws Exception {
        var body = """
                [{"eventId":"%s","occurredAt":"%s","source":"s","action":"ESCALATED"},
                 {"eventId":"nope","occurredAt":"%s","source":"s","action":""}]
                """.formatted(UUID.randomUUID(), OCCURRED_AT, OCCURRED_AT);

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[0].index").value(1))
                .andExpect(jsonPath("$.errors[0].eventId").value("nope"))
                .andExpect(jsonPath("$.errors[0].field").value("eventId"))
                .andExpect(jsonPath("$.errors[1].field").value("action"));
    }

    @Test
    void rejectsATooLargeBatchWith413() throws Exception {
        properties.setMaxBatchSize(1);
        var body = "[{},{}]";

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void rateLimitIsAnswered429WithRetryAfter() throws Exception {
        properties.setRateLimitPerMinute(1);
        var body = """
                [{"eventId":"%s","occurredAt":"%s","source":"s","action":"ESCALATED"}]
                """;

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(UUID.randomUUID(), OCCURRED_AT)))
                .andExpect(status().isOk());
        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(UUID.randomUUID(), OCCURRED_AT)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void storageLimitIsAnswered507() throws Exception {
        properties.setMaxEventsPerInstance(0);
        var body = """
                [{"eventId":"%s","occurredAt":"%s","source":"s","action":"ESCALATED"}]
                """.formatted(UUID.randomUUID(), OCCURRED_AT);

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isInsufficientStorage())
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void malformedJsonIsAnswered400() throws Exception {
        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content("[{\"eventId\": "))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).saveAndFlush(any());
    }

    @Test
    void tooLargeBodyIsAnswered413BeforeItIsParsed() throws Exception {
        properties.setMaxRequestBytes(100);
        // not JSON: parsing it would be answered with 400
        var body = "x".repeat(101);

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("100 bytes")));
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).saveAndFlush(any());
    }

    @Test
    void bodyOfExactlyTheMaximumSizeIsAccepted() throws Exception {
        var body = """
                [{"eventId":"%s","occurredAt":"%s","source":"s","action":"ESCALATED"}]
                """.formatted(UUID.randomUUID(), OCCURRED_AT);
        properties.setMaxRequestBytes(body.length());

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    @Test
    void bodyWithoutDeclaredLengthIsReadOnlyUpToTheLimit() {
        properties.setMaxRequestBytes(100);
        var endless = new java.io.InputStream() {
            private int read;

            @Override
            public int read() {
                read++;
                return ' ';
            }
        };
        var message = new org.springframework.http.HttpInputMessage() {
            @Override
            public org.springframework.http.HttpHeaders getHeaders() {
                return new org.springframework.http.HttpHeaders();
            }

            @Override
            public java.io.InputStream getBody() {
                return endless;
            }
        };

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new DeviceAuditEventBodyLimit(properties)
                        .beforeBodyRead(message, null, null, null))
                .isInstanceOf(org.eclipse.slm.service_management.features.service_deployment.api.auditevents
                        .DeviceAuditEventBatchTooLargeException.class);
        org.assertj.core.api.Assertions.assertThat(endless.read).isEqualTo(101);
    }

    @Test
    void failedInsertWithoutAStoredRowIsAnswered500NotSuccess() throws Exception {
        when(repository.saveAndFlush(any()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("Data too long"));
        var body = """
                [{"eventId":"%s","occurredAt":"%s","source":"s","action":"ESCALATED"}]
                """.formatted(UUID.randomUUID(), OCCURRED_AT);

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("resend")))
                .andExpect(jsonPath("$.accepted").doesNotExist());
    }

    @Test
    void concurrentlyStoredDuplicateIsStillAnswered200() throws Exception {
        var eventId = UUID.randomUUID();
        var event = AuditEventTestData.event(eventId);
        var stored = new DeviceAuditEventEntity(serviceInstanceId, eventId);
        stored.setContentHash(handler.contentHash(new DeviceAuditEventValidator(properties).validate(List.of(event)).get(0)));
        when(repository.saveAndFlush(any()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("Duplicate entry"));
        when(repository.findById(stored.getChangeLogEntryId()))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(stored));
        var body = new tools.jackson.databind.json.JsonMapper().writeValueAsString(List.of(event));

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicates[0]").value(eventId.toString()))
                .andExpect(jsonPath("$.accepted", hasSize(0)));
    }

    @Test
    void nonJwtAuthenticationIsAnswered403() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "api-key-user", null, List.of(new SimpleGrantedAuthority("ROLE_API_KEY"))));

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content("[]"))
                .andExpect(status().isForbidden());
    }

    @Test
    void reportingWithoutTheDeviceRoleIsAnswered403() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(userTokenWithoutDeviceRole(List.of("/users/x")));
        var body = """
                [{"eventId":"%s","occurredAt":"%s","source":"s","action":"ESCALATED"}]
                """.formatted(UUID.randomUUID(), OCCURRED_AT);

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("slm-device")));
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).saveAndFlush(any());
    }

    @Test
    void readingWithoutTheDeviceRoleIsAllowed() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(userTokenWithoutDeviceRole(List.of("/users/x")));
        when(repository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class)))
                .thenAnswer(i -> new org.springframework.data.domain.PageImpl<>(List.of(),
                        (org.springframework.data.domain.Pageable) i.getArgument(1), 0));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void unknownInstanceIs404ForItsOwnClient() throws Exception {
        var unknownInstance = UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(serviceAccountToken(
                ServiceInstanceClientCredentialsIssuer.clientId(unknownInstance), List.of()));

        mockMvc.perform(post("/services/instances/" + unknownInstance + "/audit-events")
                        .contentType(MediaType.APPLICATION_JSON).content("[]"))
                .andExpect(status().isNotFound());
    }

    @Test
    void reportingForAnotherInstanceIsAnswered403() throws Exception {
        var otherInstance = UUID.randomUUID();
        when(serviceInstancePersistence.getByIdUnfiltered(otherInstance)).thenReturn(Optional.of(mock(ServiceInstance.class)));
        var body = """
                [{"eventId":"%s","occurredAt":"%s","source":"s","action":"ESCALATED"}]
                """.formatted(UUID.randomUUID(), OCCURRED_AT);

        mockMvc.perform(post("/services/instances/" + otherInstance + "/audit-events")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("slm-service-" + otherInstance)))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("azp")));
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).saveAndFlush(any());
    }

    @Test
    void ownerGroupMemberWithTheDeviceRoleIsAnswered403() throws Exception {
        // device account in the owner group (the former way to report): the token is not the instance's client
        SecurityContextHolder.getContext().setAuthentication(serviceAccountToken("edge-guard", List.of("/users/x")));
        var body = """
                [{"eventId":"%s","occurredAt":"%s","source":"s","action":"ESCALATED"}]
                """.formatted(UUID.randomUUID(), OCCURRED_AT);

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).saveAndFlush(any());
    }

    @Test
    void ownClientReadsItsEvents() throws Exception {
        when(repository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class)))
                .thenAnswer(i -> new org.springframework.data.domain.PageImpl<>(List.of(),
                        (org.springframework.data.domain.Pageable) i.getArgument(1), 0));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path()))
                .andExpect(status().isOk());
    }
}
