package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionTargetsResolverTest {

    private final UUID resourceId = UUID.randomUUID();
    private final UUID hostnameOnlyResourceId = UUID.randomUUID();
    private final UUID addresslessResourceId = UUID.randomUUID();
    private final UUID serviceId = UUID.randomUUID();
    private final UUID credentialId = UUID.randomUUID();

    private final ExecutionTargetsResolver.Lookups lookups = new ExecutionTargetsResolver.Lookups() {
        @Override
        public Optional<ResourceAddress> resourceAddress(UUID id) {
            if (id.equals(resourceId)) {
                return Optional.of(new ResourceAddress("10.0.0.5", "host-a"));
            }
            if (id.equals(hostnameOnlyResourceId)) {
                return Optional.of(new ResourceAddress("  ", "host-b.local"));
            }
            if (id.equals(addresslessResourceId)) {
                return Optional.of(new ResourceAddress("", null));
            }
            return Optional.empty();
        }

        @Override
        public List<RemoteAccessDTOReadMinimal> remoteAccesses(UUID nodeId) {
            return List.of(new RemoteAccessDTOReadMinimal(UUID.randomUUID(), credentialId, "ubuntu", 22, ConnectionType.ssh));
        }

        @Override
        public List<ServiceInstance> serviceInstances(String serviceName) {
            return switch (serviceName) {
                case "docker-1" -> List.of(new ServiceInstance(serviceId, resourceId, "10.0.0.5", 0, List.of("docker"),
                        Map.of("version", "27")));
                case "docker-multi" -> List.of(
                        new ServiceInstance(serviceId, resourceId, "10.0.0.5", 0, List.of(), Map.of()),
                        new ServiceInstance(UUID.randomUUID(), hostnameOnlyResourceId, "10.0.0.6", 0, List.of(), Map.of()));
                case "no-id" -> List.of(new ServiceInstance(null, resourceId, "10.0.0.5", 0, List.of(), Map.of()));
                default -> List.of();
            };
        }
    };

    private final ExecutionTargetsResolver resolver = new ExecutionTargetsResolver();

    @Test
    void resolvesResourceTargets() {
        var result = resolver.resolve(new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh")), lookups);

        assertThat(result.resourceId()).isEqualTo(resourceId);
        assertThat(result.capabilityServiceId()).isNull();
        assertThat(result.capabilitySecrets()).isNull();
        assertThat(result.hosts()).hasSize(1);
        assertThat(result.hosts().get(0).name()).isEqualTo("10.0.0.5");
        assertThat(result.hosts().get(0).credentialId()).isEqualTo(credentialId);
    }

    @Test
    void blankIpFallsBackToHostname() {
        var result = resolver.resolve(new ExecutionTargetsRequestDTO(hostnameOnlyResourceId, null, Set.of("ssh")), lookups);

        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::name).containsExactly("host-b.local");
    }

    @Test
    void resourceWithoutAddressThrowsDistinctException() {
        assertThatThrownBy(() -> resolver.resolve(
                new ExecutionTargetsRequestDTO(addresslessResourceId, null, Set.of("ssh")), lookups))
                .isInstanceOf(ResourceWithoutAddressException.class);
    }

    @Test
    void resolvesServiceTargetsWithMetaAndSecretsRef() {
        var result = resolver.resolve(new ExecutionTargetsRequestDTO(resourceId, "docker-1", Set.of("ssh")), lookups);

        assertThat(result.capabilityServiceId()).isEqualTo(serviceId);
        assertThat(result.serviceMeta()).containsEntry("version", "27");
        assertThat(result.capabilitySecrets()).isEqualTo(new VaultSecretRefDTO("capabilities", serviceId.toString()));
        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::groups).containsExactly(List.of("docker", "ssh"));
    }

    @Test
    void unknownResourceThrows() {
        assertThatThrownBy(() -> resolver.resolve(
                new ExecutionTargetsRequestDTO(UUID.randomUUID(), null, Set.of("ssh")), lookups))
                .isInstanceOf(ExecutionTargetNotFoundException.class);
    }

    @Test
    void unknownServiceThrows() {
        assertThatThrownBy(() -> resolver.resolve(
                new ExecutionTargetsRequestDTO(resourceId, "missing", Set.of("ssh")), lookups))
                .isInstanceOf(ExecutionTargetNotFoundException.class);
    }

    @Test
    void serviceInstanceWithoutServiceIdIsTreatedAsNotFound() {
        assertThatThrownBy(() -> resolver.resolve(
                new ExecutionTargetsRequestDTO(resourceId, "no-id", Set.of("ssh")), lookups))
                .isInstanceOf(ExecutionTargetNotFoundException.class);
    }

    @Test
    void nullRequestIsInvalid() {
        assertThatThrownBy(() -> resolver.resolve(null, lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void missingResourceIdIsInvalid() {
        assertThatThrownBy(() -> resolver.resolve(new ExecutionTargetsRequestDTO(null, null, Set.of("ssh")), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
        assertThatThrownBy(() -> resolver.resolve(new ExecutionTargetsRequestDTO(null, "docker-1", Set.of("ssh")), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void blankServiceNameIsInvalid() {
        assertThatThrownBy(() -> resolver.resolve(new ExecutionTargetsRequestDTO(resourceId, "  ", Set.of("ssh")), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void nullAndBlankConnectionTypesAreIgnored() {
        var types = new HashSet<String>();
        types.add(null);
        types.add(" ");
        types.add("ssh");

        var result = resolver.resolve(new ExecutionTargetsRequestDTO(resourceId, null, types), lookups);

        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::connectionType).containsExactly("ssh");
    }

    @Test
    void nullConnectionTypesYieldNoHosts() {
        var result = resolver.resolve(new ExecutionTargetsRequestDTO(resourceId, null, null), lookups);

        assertThat(result.hosts()).isEmpty();
    }

    @Test
    void resolvesHostsOfPrimaryAndAdditionalResources() {
        var request = new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh"),
                List.of(hostnameOnlyResourceId, resourceId, hostnameOnlyResourceId));

        var result = resolver.resolve(request, lookups);

        assertThat(result.resourceId()).isEqualTo(resourceId);
        assertThat(result.capabilitySecrets()).isNull();
        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::name).containsExactly("10.0.0.5", "host-b.local");
        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::resourceId)
                .containsExactly(resourceId, hostnameOnlyResourceId);
    }

    @Test
    void unknownAdditionalResourceFailsTheWholeRequest() {
        var request = new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh"), List.of(UUID.randomUUID()));

        assertThatThrownBy(() -> resolver.resolve(request, lookups)).isInstanceOf(ExecutionTargetNotFoundException.class);
    }

    @Test
    void additionalResourceWithoutAddressFails() {
        var request = new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh"), List.of(addresslessResourceId));

        assertThatThrownBy(() -> resolver.resolve(request, lookups)).isInstanceOf(ResourceWithoutAddressException.class);
    }

    @Test
    void additionalResourceWithoutMatchingRemoteAccessFails() {
        var request = new ExecutionTargetsRequestDTO(resourceId, null, Set.of("winrm"), List.of(hostnameOnlyResourceId));

        // ssh-only remote accesses: no host for the primary, hence also none for the additional one
        assertThatThrownBy(() -> resolver.resolve(request, lookups)).isInstanceOf(ExecutionTargetNotFoundException.class);
    }

    @Test
    void nullAdditionalResourceIdIsInvalid() {
        var ids = new java.util.ArrayList<UUID>();
        ids.add(null);

        assertThatThrownBy(() -> resolver.resolve(new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh"), ids), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void tooManyAdditionalResourcesAreInvalid() {
        var ids = java.util.stream.IntStream.range(0, ExecutionTargetsResolver.MAX_ADDITIONAL_RESOURCES + 1)
                .mapToObj(i -> UUID.randomUUID()).toList();

        assertThatThrownBy(() -> resolver.resolve(new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh"), ids), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void multiHostServiceOmitsCapabilitySecrets() {
        var result = resolver.resolve(new ExecutionTargetsRequestDTO(resourceId, "docker-multi", Set.of("ssh")), lookups);

        assertThat(result.capabilityServiceId()).isEqualTo(serviceId);
        assertThat(result.capabilitySecrets()).isNull();
        assertThat(result.hosts()).hasSize(2);
    }

    @Test
    void serviceWithAdditionalResourcesOmitsCapabilitySecretsAndAddsHosts() {
        var result = resolver.resolve(
                new ExecutionTargetsRequestDTO(resourceId, "docker-1", Set.of("ssh"), List.of(hostnameOnlyResourceId)), lookups);

        assertThat(result.capabilitySecrets()).isNull();
        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::name).containsExactly("10.0.0.5", "host-b.local");
    }
}
