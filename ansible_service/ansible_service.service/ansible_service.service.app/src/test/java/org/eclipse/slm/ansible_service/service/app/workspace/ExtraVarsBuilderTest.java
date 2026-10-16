package org.eclipse.slm.ansible_service.service.app.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.ansible_service.service.app.context.ResolvedJobContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExtraVarsBuilderTest {

    private final UUID jobId = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private final UUID resourceId = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID csId = UUID.fromString("44444444-4444-4444-4444-444444444444");

    private ResolvedJobContext context(Map<String, Object> vars) {
        return new ResolvedJobContext(resourceId, "docker-1", csId, Map.of("version", "27"), List.of(),
                Map.of("api_key", "k-123"), Map.of("registry", Map.of("username", "u", "password", "p-456")),
                Map.of("admin_password", "pw-789"), vars, null, null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void writesSlmAndSecretsNamespaces() throws Exception {
        var bundle = new WorkspaceBundle();
        new ExtraVarsBuilder().write(jobId, context(Map.of("docker_compose_file", "services: {}")), bundle);

        var extravars = new ObjectMapper().readValue(bundle.text("env/extravars"), Map.class);
        var slm = (Map<String, Object>) extravars.get("slm");
        assertThat(slm).containsEntry("job_id", jobId.toString())
                .containsEntry("resource_id", resourceId.toString())
                .containsEntry("service_name", "docker-1")
                .containsEntry("capability_service_id", csId.toString())
                .containsEntry("service_meta", Map.of("version", "27"));

        var secrets = (Map<String, Object>) extravars.get("slm_secrets");
        assertThat(secrets).containsEntry("capability", Map.of("api_key", "k-123"))
                .containsEntry("params", Map.of("admin_password", "pw-789"))
                .containsEntry("refs", Map.of("registry", Map.of("username", "u", "password", "p-456")));

        assertThat(extravars).containsEntry("docker_compose_file", "services: {}");
        assertThat(bundle.entries().get("env/extravars").mode()).isEqualTo(0600);
    }

    @Test
    void rejectsReservedVariableNames() {
        assertThatThrownBy(() -> new ExtraVarsBuilder().write(jobId, context(Map.of("slm", "x")), new WorkspaceBundle()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("slm");
        assertThatThrownBy(() -> new ExtraVarsBuilder().write(jobId, context(Map.of("slm_secrets", "x")), new WorkspaceBundle()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("slm_secrets");
    }

    @Test
    @SuppressWarnings("unchecked")
    void nullIdsAreOmitted() throws Exception {
        var ctx = new ResolvedJobContext(resourceId, null, null, Map.of(), List.of(), Map.of(), Map.of(), Map.of(),
                Map.of(), null, null);
        var bundle = new WorkspaceBundle();
        new ExtraVarsBuilder().write(jobId, ctx, bundle);

        var slm = (Map<String, Object>) new ObjectMapper().readValue(bundle.text("env/extravars"), Map.class).get("slm");
        assertThat(slm).doesNotContainKeys("service_name", "capability_service_id");
    }
}
