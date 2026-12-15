package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.serviceAccountToken;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeviceAuditEventsRestControllerTest {

    private final UUID serviceInstanceId = UUID.randomUUID();
    private DeviceAuditEventJpaRepository repository;
    private ServiceInstancePersistence serviceInstancePersistence;
    private DeviceAuditEventProperties properties;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(DeviceAuditEventJpaRepository.class);
        serviceInstancePersistence = mock(ServiceInstancePersistence.class);
        ObjectProvider<ChangeLogService> changeLogServiceProvider = mock(ObjectProvider.class);
        properties = new DeviceAuditEventProperties();
        var handler = new DeviceAuditEventHandler(repository, serviceInstancePersistence,
                new DeviceAuditEventValidator(properties), properties, changeLogServiceProvider);
        mockMvc = MockMvcBuilders.standaloneSetup(new DeviceAuditEventsRestController(handler)).build();

        when(serviceInstancePersistence.getById(eq(serviceInstanceId), any(UserContext.class)))
                .thenReturn(Optional.of(mock(ServiceInstance.class)));
        when(repository.findById(any())).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        SecurityContextHolder.getContext().setAuthentication(serviceAccountToken("edge-guard", List.of("/users/x")));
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
                [{"eventId":"%s","occurredAt":"2026-12-15T10:15:30Z","source":"edge-guard@host-1",
                  "actor":"agent-7","action":"CHANGE_BLOCKED","policyId":"p","policyVersion":"1","policyHash":"h",
                  "summary":"blocked","details":{"rule":"max-cpu","limit":80},"sequence":12}]
                """.formatted(eventId);

        mockMvc.perform(post(path()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted[0]").value(eventId.toString()))
                .andExpect(jsonPath("$.duplicates", hasSize(0)));
    }

    @Test
    void rejectsAnInvalidBatchWithErrorsPerEvent() throws Exception {
        var body = """
                [{"eventId":"%s","occurredAt":"2026-12-15T10:15:30Z","source":"s","action":"ESCALATED"},
                 {"eventId":"nope","occurredAt":"2026-12-15T10:15:30Z","source":"s","action":""}]
                """.formatted(UUID.randomUUID());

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
    void unknownOrInaccessibleInstanceIs404() throws Exception {
        var otherInstance = UUID.randomUUID();
        when(serviceInstancePersistence.getById(eq(otherInstance), any(UserContext.class))).thenReturn(Optional.empty());

        mockMvc.perform(post("/services/instances/" + otherInstance + "/audit-events")
                        .contentType(MediaType.APPLICATION_JSON).content("[]"))
                .andExpect(status().isNotFound());
    }
}
