package org.eclipse.slm.ansible_service.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.*;
import org.junit.jupiter.api.Test;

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
        var request = new AnsibleJobCreateRequest(action, UUID.randomUUID(), "docker-1",
                Map.of("docker_compose_file", "services: {}"), Map.of("admin_password", "s3cret"),
                new JobCorrelation("CAPABILITY_JOB", "42"));

        var json = mapper.writeValueAsString(request);
        var parsed = mapper.readValue(json, AnsibleJobCreateRequest.class);

        assertThat(parsed).isEqualTo(request);
        assertThat(json).contains("\"secretRefs\"").contains("\"correlation\"");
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
    }
}
