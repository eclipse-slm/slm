package org.eclipse.slm.ansible_service.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventType;
import org.eclipse.slm.ansible_service.api.model.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ApiSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void createRequestRoundTrip() throws Exception {
        var action = new AnsibleActionDTO("https://git.example/repo.git", "main", "install.yml", null,
                Set.of("ssh"), List.of(new NamedSecretRef("demo", "registries", "xyz")), null, false, 15, null);
        var request = new AnsibleJobCreateRequest(action, List.of(AnsibleJobTargetDTO.of(UUID.randomUUID(), "g1")), "docker-1",
                Map.of("docker_compose_file", "services: {}"), Map.of("admin_password", "s3cret"),
                new JobCorrelation("CAPABILITY_JOB", "42"));

        var json = mapper.writeValueAsString(request);
        var parsed = mapper.readValue(json, AnsibleJobCreateRequest.class);

        assertThat(parsed).isEqualTo(request);
        assertThat(json).contains("\"secretRefs\"").contains("\"correlation\"");
    }

    @Test
    void secretOutputPathRoundTripAndLegacyJsonWithoutIt() throws Exception {
        var request = new AnsibleJobCreateRequest(null, null, "s", Map.of(), Map.of(), null, "resources/c1");

        var json = mapper.writeValueAsString(request);

        assertThat(json).contains("\"secretOutputPath\":\"resources/c1\"");
        assertThat(mapper.readValue(json, AnsibleJobCreateRequest.class).secretOutputPath()).isEqualTo("resources/c1");
        assertThat(mapper.readValue("{\"serviceName\":\"s\"}", AnsibleJobCreateRequest.class).secretOutputPath())
                .isNull();
        assertThat(AnsibleJobErrorCode.valueOf("SECRET_OUTPUT_NOT_CONFIGURED")).isNotNull();
    }

    @Test
    void finalStatuses() {
        assertThat(AnsibleJobStatus.SUCCESSFUL.isFinal()).isTrue();
        assertThat(AnsibleJobStatus.FAILED.isFinal()).isTrue();
        assertThat(AnsibleJobStatus.CANCELED.isFinal()).isTrue();
        assertThat(AnsibleJobStatus.TIMED_OUT.isFinal()).isTrue();
        assertThat(AnsibleJobStatus.RUNNING.isFinal()).isFalse();
        assertThat(AnsibleJobStatus.PENDING.isFinal()).isFalse();
    }

    @Test
    void eventMessageRoutingKey() throws Exception {
        var message = new AnsibleJobEventMessage(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL,
                new JobCorrelation("SERVICE_DEPLOYMENT", "7"), null, null, Map.of("vm_ip", "10.0.0.42"));

        assertThat(message.getExchangeName()).isEqualTo("ansible");
        assertThat(message.getRoutingKey()).isEqualTo("ansible-job.changed");

        var parsed = mapper.readValue(mapper.writeValueAsString(message), AnsibleJobEventMessage.class);
        assertThat(parsed.getArtifactData()).containsEntry("vm_ip", "10.0.0.42");
        assertThat(parsed.getCorrelation().type()).isEqualTo("SERVICE_DEPLOYMENT");
        assertThat(parsed.getEventType()).isEqualTo(AnsibleJobEventType.CHANGED);
        assertThat(parsed.getJobId()).isEqualTo(message.getJobId());
        assertThat(parsed.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
    }

    @Test
    void eventMessageWithErrorRoundTrip() throws Exception {
        var message = new AnsibleJobEventMessage(UUID.randomUUID(), AnsibleJobStatus.FAILED,
                new JobCorrelation("SERVICE_DEPLOYMENT", "7"), AnsibleJobErrorCode.PLAYBOOK_FAILED, "boom", null);

        var parsed = mapper.readValue(mapper.writeValueAsString(message), AnsibleJobEventMessage.class);

        assertThat(parsed.getJobId()).isEqualTo(message.getJobId());
        assertThat(parsed.getStatus()).isEqualTo(AnsibleJobStatus.FAILED);
        assertThat(parsed.getErrorCode()).isEqualTo(AnsibleJobErrorCode.PLAYBOOK_FAILED);
        assertThat(parsed.getErrorMessage()).isEqualTo("boom");
        assertThat(parsed.getEventType()).isEqualTo(AnsibleJobEventType.CHANGED);
    }

    @Test
    void eventMessageWithUnknownEnumValuesDeserialisesToNull() throws Exception {
        // a newer ansible_service may send status / error code / event type values this consumer does not know yet
        var jobId = UUID.randomUUID();
        var json = "{\"jobId\":\"" + jobId + "\",\"status\":\"SOME_FUTURE_STATUS\","
                + "\"correlation\":{\"type\":\"SERVICE_DEPLOYMENT\",\"id\":\"7\"},"
                + "\"errorCode\":\"SOME_FUTURE_ERROR\",\"errorMessage\":\"boom\","
                + "\"eventType\":\"SOME_FUTURE_EVENT\",\"exchangeName\":\"ansible\"}";

        var parsed = new ObjectMapper().readValue(json, AnsibleJobEventMessage.class);

        assertThat(parsed.getJobId()).isEqualTo(jobId);
        assertThat(parsed.getStatus()).isNull();
        assertThat(parsed.getErrorCode()).isNull();
        assertThat(parsed.getErrorMessage()).isEqualTo("boom");
        assertThat(parsed.getCorrelation().type()).isEqualTo("SERVICE_DEPLOYMENT");
    }

    @Test
    void jobDtoRoundTrip() throws Exception {
        var now = Instant.parse("2026-01-02T03:04:05.123Z");
        var dto = new AnsibleJobDTO(UUID.randomUUID(), "owner", AnsibleJobStatus.FAILED,
                AnsibleJobErrorCode.PLAYBOOK_FAILED, "boom", new JobCorrelation("CAPABILITY_JOB", "42"),
                List.of(UUID.randomUUID(), UUID.randomUUID()), "docker-1", "https://git.example/repo.git", "main", "install.yml", "img:1",
                now, now.plusSeconds(1), now.plusSeconds(2), Map.of("vm_ip", "10.0.0.42"),
                Map.of("host1", new HostRecap(5, 2, 1, 0, 3, 1, 2)));

        var parsed = mapper.readValue(mapper.writeValueAsString(dto), AnsibleJobDTO.class);

        assertThat(parsed).isEqualTo(dto);
        assertThat(parsed.createdAt()).isEqualTo(now);
        assertThat(parsed.recap().get("host1").failures()).isEqualTo(1);
        assertThat(parsed.logsPurgedAt()).isNull();
    }

    @Test
    void jobDtoWithPurgedLogRoundTrip() throws Exception {
        var now = Instant.parse("2026-01-02T03:04:05.123Z");
        var dto = new AnsibleJobDTO(UUID.randomUUID(), "owner", AnsibleJobStatus.SUCCESSFUL, null, null, null,
                List.of(), null, "https://git.example/repo.git", "main", "install.yml", "img:1",
                now, now, now, null, null, now.plusSeconds(90L * 24 * 3600), 90L);

        var json = mapper.writeValueAsString(dto);
        var parsed = mapper.readValue(json, AnsibleJobDTO.class);

        assertThat(parsed).isEqualTo(dto);
        assertThat(json).contains("\"logsPurgedAt\"").contains("\"logRetentionDays\":90");
    }

    @Test
    void jobDtoWithoutPurgeFieldsIsReadFromOlderJson() throws Exception {
        var parsed = mapper.readValue("{\"id\":\"" + UUID.randomUUID() + "\",\"status\":\"SUCCESSFUL\"}",
                AnsibleJobDTO.class);

        assertThat(parsed.logsPurgedAt()).isNull();
        assertThat(parsed.logRetentionDays()).isNull();
    }

    @Test
    void createRequestToStringMasksSecrets() {
        var request = new AnsibleJobCreateRequest(null, List.of(AnsibleJobTargetDTO.of(UUID.randomUUID())), "docker-1",
                Map.of("a", "b"), Map.of("admin_password", "s3cret"), null);

        assertThat(request.toString()).doesNotContain("s3cret").contains("admin_password");
        assertThat(new AnsibleJobCreateRequest(null, null, null, null, null, null).toString())
                .contains("secretVars=null");
    }
}
