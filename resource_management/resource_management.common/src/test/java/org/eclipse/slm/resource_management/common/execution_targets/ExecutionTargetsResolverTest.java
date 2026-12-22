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
            return List.of(new RemoteAccessDTOReadMinimal(UUID.randomUUID(), credentialId, "ubuntu", 22, ConnectionType.ssh, "group/credential"));
        }

        @Override
        public List<ServiceInstance> serviceInstances(String serviceName) {
            return switch (serviceName) {
                case "docker-1" -> List.of(new ServiceInstance(serviceId, resourceId, "10.0.0.5", 0, List.of("docker"),
                        Map.of("version", "27"), false, "group/" + serviceId));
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
        var result = resolver.resolve(ExecutionTargetsRequestDTO.ofResource(resourceId, null, Set.of("ssh")), lookups);

        assertThat(result.capabilityServiceId()).isNull();
        assertThat(result.capabilitySecrets()).isNull();
        assertThat(result.hosts()).hasSize(1);
        assertThat(result.hosts().get(0).name()).isEqualTo("10.0.0.5");
        assertThat(result.hosts().get(0).credentialId()).isEqualTo(credentialId);
        assertThat(result.hosts().get(0).credentialPath()).isEqualTo("group/credential");
    }

    @Test
    void blankIpFallsBackToHostname() {
        var result = resolver.resolve(ExecutionTargetsRequestDTO.ofResource(hostnameOnlyResourceId, null, Set.of("ssh")), lookups);

        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::name).containsExactly("host-b.local");
    }

    @Test
    void resourceWithoutAddressThrowsDistinctException() {
        assertThatThrownBy(() -> resolver.resolve(
                ExecutionTargetsRequestDTO.ofResource(addresslessResourceId, null, Set.of("ssh")), lookups))
                .isInstanceOf(ResourceWithoutAddressException.class);
    }

    @Test
    void resolvesServiceTargetsWithMetaAndSecretsRef() {
        var result = resolver.resolve(ExecutionTargetsRequestDTO.ofResource(resourceId, "docker-1", Set.of("ssh")), lookups);

        assertThat(result.capabilityServiceId()).isEqualTo(serviceId);
        assertThat(result.serviceMeta()).containsEntry("version", "27");
        assertThat(result.capabilitySecrets()).isEqualTo(new VaultSecretRefDTO("capabilities", "group/" + serviceId));
        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::groups).containsExactly(List.of("docker", "ssh"));
    }

    @Test
    void unknownResourceThrows() {
        assertThatThrownBy(() -> resolver.resolve(
                ExecutionTargetsRequestDTO.ofResource(UUID.randomUUID(), null, Set.of("ssh")), lookups))
                .isInstanceOf(ExecutionTargetNotFoundException.class);
    }

    @Test
    void unknownServiceThrows() {
        assertThatThrownBy(() -> resolver.resolve(
                ExecutionTargetsRequestDTO.ofResource(resourceId, "missing", Set.of("ssh")), lookups))
                .isInstanceOf(ExecutionTargetNotFoundException.class);
    }

    @Test
    void serviceInstanceWithoutServiceIdIsTreatedAsNotFound() {
        assertThatThrownBy(() -> resolver.resolve(
                ExecutionTargetsRequestDTO.ofResource(resourceId, "no-id", Set.of("ssh")), lookups))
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
        assertThatThrownBy(() -> resolver.resolve(new ExecutionTargetsRequestDTO(java.util.Collections.singletonList(null), "docker-1", Set.of("ssh")), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void blankServiceNameIsInvalid() {
        assertThatThrownBy(() -> resolver.resolve(ExecutionTargetsRequestDTO.ofResource(resourceId, "  ", Set.of("ssh")), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void nullAndBlankConnectionTypesAreIgnored() {
        var types = new HashSet<String>();
        types.add(null);
        types.add(" ");
        types.add("ssh");

        var result = resolver.resolve(ExecutionTargetsRequestDTO.ofResource(resourceId, null, types), lookups);

        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::connectionType).containsExactly("ssh");
    }

    @Test
    void nullConnectionTypesYieldNoHosts() {
        var result = resolver.resolve(ExecutionTargetsRequestDTO.ofResource(resourceId, null, null), lookups);

        assertThat(result.hosts()).isEmpty();
    }

    private static ExecutionTargetsRequestDTO request(String serviceName, Set<String> types, ExecutionTargetResourceDTO... targets) {
        return new ExecutionTargetsRequestDTO(java.util.Arrays.asList(targets), serviceName, types);
    }

    @Test
    void resolvesHostsOfAllResourcesInRequestOrderWithExtraGroups() {
        var request = request(null, Set.of("ssh"),
                new ExecutionTargetResourceDTO(hostnameOnlyResourceId, List.of("k3s_agent", "scale_target")),
                new ExecutionTargetResourceDTO(resourceId, List.of("k3s_server")));

        var result = resolver.resolve(request, lookups);

        assertThat(result.capabilitySecrets()).isNull();
        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::name).containsExactly("host-b.local", "10.0.0.5");
        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::resourceId)
                .containsExactly(hostnameOnlyResourceId, resourceId);
        assertThat(result.hosts().get(0).groups()).containsExactly("ssh", "k3s_agent", "scale_target");
        assertThat(result.hosts().get(1).groups()).containsExactly("ssh", "k3s_server");
    }

    @Test
    void unknownResourceFailsTheWholeRequest() {
        var request = request(null, Set.of("ssh"), new ExecutionTargetResourceDTO(resourceId),
                new ExecutionTargetResourceDTO(UUID.randomUUID()));

        assertThatThrownBy(() -> resolver.resolve(request, lookups)).isInstanceOf(ExecutionTargetNotFoundException.class);
    }

    @Test
    void resourceWithoutAddressFails() {
        var request = request(null, Set.of("ssh"), new ExecutionTargetResourceDTO(resourceId),
                new ExecutionTargetResourceDTO(addresslessResourceId));

        assertThatThrownBy(() -> resolver.resolve(request, lookups)).isInstanceOf(ResourceWithoutAddressException.class);
    }

    @Test
    void resourceWithoutMatchingRemoteAccessFails() {
        var request = request(null, Set.of("winrm"), new ExecutionTargetResourceDTO(resourceId),
                new ExecutionTargetResourceDTO(hostnameOnlyResourceId));

        // ssh-only remote accesses: no host for any resource
        assertThatThrownBy(() -> resolver.resolve(request, lookups)).isInstanceOf(ExecutionTargetNotFoundException.class);
    }

    @Test
    void nullTargetIsInvalid() {
        var targets = new java.util.ArrayList<ExecutionTargetResourceDTO>();
        targets.add(null);

        assertThatThrownBy(() -> resolver.resolve(new ExecutionTargetsRequestDTO(targets, null, Set.of("ssh")), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void duplicateResourcesAreInvalid() {
        var request = request(null, Set.of("ssh"), new ExecutionTargetResourceDTO(resourceId),
                new ExecutionTargetResourceDTO(resourceId, List.of("a")));

        assertThatThrownBy(() -> resolver.resolve(request, lookups)).isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void emptyTargetsAreInvalid() {
        assertThatThrownBy(() -> resolver.resolve(new ExecutionTargetsRequestDTO(List.of(), null, Set.of("ssh")), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void tooManyTargetsAreInvalid() {
        var targets = java.util.stream.IntStream.range(0, ExecutionTargetsResolver.MAX_TARGETS + 1)
                .mapToObj(i -> new ExecutionTargetResourceDTO(UUID.randomUUID())).toList();

        assertThatThrownBy(() -> resolver.resolve(new ExecutionTargetsRequestDTO(targets, null, Set.of("ssh")), lookups))
                .isInstanceOf(InvalidExecutionTargetsRequestException.class);
    }

    @Test
    void serviceHostsGetTheExtraGroupsOfTheirResource() {
        var result = resolver.resolve(request("docker-1", Set.of("ssh"),
                new ExecutionTargetResourceDTO(resourceId, List.of("extra"))), lookups);

        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::groups).containsExactly(List.of("docker", "ssh", "extra"));
        assertThat(result.capabilitySecrets()).isNotNull();
    }

    @Test
    void clusterServiceOmitsCapabilitySecrets() {
        var result = resolver.resolve(ExecutionTargetsRequestDTO.ofResource(resourceId, "docker-multi", Set.of("ssh")), lookups);

        assertThat(result.capabilityServiceId()).isEqualTo(serviceId);
        assertThat(result.capabilitySecrets()).isNull();
        assertThat(result.hosts()).hasSize(2);
    }

    @Test
    void serviceWithSeveralResourcesOmitsCapabilitySecretsAndAddsHosts() {
        var result = resolver.resolve(request("docker-1", Set.of("ssh"), new ExecutionTargetResourceDTO(resourceId),
                new ExecutionTargetResourceDTO(hostnameOnlyResourceId)), lookups);

        assertThat(result.capabilitySecrets()).isNull();
        assertThat(result.hosts()).extracting(ExecutionTargetHostDTO::name).containsExactly("10.0.0.5", "host-b.local");
    }
}
