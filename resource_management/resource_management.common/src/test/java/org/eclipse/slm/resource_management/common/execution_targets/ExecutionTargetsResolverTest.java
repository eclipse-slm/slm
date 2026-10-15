package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionTargetsResolverTest {

    private final UUID resourceId = UUID.randomUUID();
    private final UUID serviceId = UUID.randomUUID();
    private final UUID credentialId = UUID.randomUUID();

    private final ExecutionTargetsResolver.Lookups lookups = new ExecutionTargetsResolver.Lookups() {
        @Override
        public Optional<String> resourceAddress(UUID id) {
            return id.equals(resourceId) ? Optional.of("10.0.0.5") : Optional.empty();
        }

        @Override
        public List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId) {
            return List.of(new RemoteAccessDTOReadMinimal(UUID.randomUUID(), credentialId, "ubuntu", 22, ConnectionType.ssh));
        }

        @Override
        public List<ServiceInstance> serviceInstances(String serviceName) {
            if (!serviceName.equals("docker-1")) {
                return List.of();
            }
            return List.of(new ServiceInstance(serviceId, resourceId, "10.0.0.5", 0, List.of("docker"),
                    Map.of("version", "27")));
        }
    };

    @Test
    void resolvesResourceTargets() {
        var result = new ExecutionTargetsResolver().resolve(
                new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh")), lookups);

        assertThat(result.resourceId()).isEqualTo(resourceId);
        assertThat(result.capabilityServiceId()).isNull();
        assertThat(result.capabilitySecrets()).isNull();
        assertThat(result.hosts()).hasSize(1);
        assertThat(result.hosts().get(0).credentialId()).isEqualTo(credentialId);
    }

    @Test
    void resolvesServiceTargetsWithMetaAndSecretsRef() {
        var result = new ExecutionTargetsResolver().resolve(
                new ExecutionTargetsRequestDTO(resourceId, "docker-1", Set.of("ssh")), lookups);

        assertThat(result.capabilityServiceId()).isEqualTo(serviceId);
        assertThat(result.serviceMeta()).containsEntry("version", "27");
        assertThat(result.capabilitySecrets()).isEqualTo(new VaultSecretRefDTO("capabilities", serviceId.toString()));
        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::groups).containsExactly(List.of("docker", "ssh"));
    }

    @Test
    void unknownResourceThrows() {
        assertThatThrownBy(() -> new ExecutionTargetsResolver().resolve(
                new ExecutionTargetsRequestDTO(UUID.randomUUID(), null, Set.of("ssh")), lookups))
                .isInstanceOf(ExecutionTargetsResolver.TargetNotFoundException.class);
    }

    @Test
    void unknownServiceThrows() {
        assertThatThrownBy(() -> new ExecutionTargetsResolver().resolve(
                new ExecutionTargetsRequestDTO(resourceId, "missing", Set.of("ssh")), lookups))
                .isInstanceOf(ExecutionTargetsResolver.TargetNotFoundException.class);
    }
}
