package org.eclipse.slm.ansible_service.service.app.targets;

import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Fixture is shaped like ExecutionTargetsDTO of resource management. */
class ExecutionTargetsJsonContractTest {

    @Test
    void deserializesResourceManagementResponse() throws Exception {
        var mapper = Jackson2ObjectMapperBuilder.json().build();
        try (var in = getClass().getResourceAsStream("/targets/execution-targets.json")) {
            var targets = mapper.readValue(in, ExecutionTargets.class);

            var resourceId = UUID.fromString("6f1c3a4e-6a43-4c5e-9d1f-0d6b3c3e9a01");
            assertThat(targets.resourceId()).isEqualTo(resourceId);
            assertThat(targets.capabilityServiceId()).isNull();
            assertThat(targets.capabilitySecrets()).isNull();
            assertThat(targets.serviceMeta()).isEqualTo(Map.of("port", "8080"));
            assertThat(targets.hosts()).containsExactly(
                    new ExecutionTargetHost("10.0.0.5", resourceId, List.of("ssh", "docker"), "ssh", 22, "ubuntu",
                            UUID.fromString("0b8e2f54-3a21-4c55-8a1e-5d7d1b2c9f10"), false),
                    new ExecutionTargetHost("localhost", null, List.of(), "local", null, null, null, true));
        }
    }

    @Test
    void requestSerializesWithResourceManagementFieldNames() throws Exception {
        var mapper = Jackson2ObjectMapperBuilder.json().build();
        var id = UUID.fromString("6f1c3a4e-6a43-4c5e-9d1f-0d6b3c3e9a01");
        var json = mapper.readTree(mapper.writeValueAsString(new ExecutionTargetsRequest(id, "svc", java.util.Set.of("ssh"))));

        assertThat(json.get("resourceId").asText()).isEqualTo(id.toString());
        assertThat(json.get("serviceName").asText()).isEqualTo("svc");
        assertThat(json.get("connectionTypes").get(0).asText()).isEqualTo("ssh");
    }

    @Test
    void requestSerializesAdditionalResourceIdsOnlyWhenSet() throws Exception {
        var mapper = Jackson2ObjectMapperBuilder.json().build();
        var id = UUID.fromString("6f1c3a4e-6a43-4c5e-9d1f-0d6b3c3e9a01");
        var other = UUID.fromString("6f1c3a4e-6a43-4c5e-9d1f-0d6b3c3e9a02");

        var without = mapper.readTree(mapper.writeValueAsString(new ExecutionTargetsRequest(id, null, java.util.Set.of("ssh"))));
        var with = mapper.readTree(mapper.writeValueAsString(
                new ExecutionTargetsRequest(id, null, java.util.Set.of("ssh"), List.of(other))));

        assertThat(without.has("additionalResourceIds")).isFalse();
        assertThat(with.get("additionalResourceIds").get(0).asText()).isEqualTo(other.toString());
    }
}
