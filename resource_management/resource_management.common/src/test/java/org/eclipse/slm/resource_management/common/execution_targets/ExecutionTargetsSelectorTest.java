package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionTargetsSelectorTest {

    private final UUID nodeA = UUID.randomUUID();
    private final UUID credA = UUID.randomUUID();

    private RemoteAccessDTOReadMinimal ssh(UUID credentialId, String user, int port) {
        return new RemoteAccessDTOReadMinimal(UUID.randomUUID(), credentialId, user, port, ConnectionType.ssh);
    }

    private RemoteAccessDTOReadMinimal winrm(UUID credentialId, String user, int port) {
        return new RemoteAccessDTOReadMinimal(UUID.randomUUID(), credentialId, user, port, ConnectionType.WinRM);
    }

    @Test
    void resourceWithoutServiceUsesRemoteAccessOfResource() {
        var hosts = ExecutionTargetsSelector.forResource(nodeA, "10.0.0.5",
                List.of(ssh(credA, "ubuntu", 22)), Set.of("ssh"));

        assertThat(hosts).containsExactly(new ExecutionTargetHostDTO(
                "10.0.0.5", nodeA, List.of("ssh"), "ssh", 22, "ubuntu", credA, false));
    }

    @Test
    void resourceRemoteAccessWithUnsupportedTypeIsIgnored() {
        var hosts = ExecutionTargetsSelector.forResource(nodeA, "10.0.0.5",
                List.of(winrm(credA, "admin", 5985)), Set.of("ssh"));

        assertThat(hosts).isEmpty();
    }

    @Test
    void serviceInstanceDelegatesToRemoteAccessOfNode() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 0,
                List.of("docker", "capability"), Map.of());

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 2222)));

        assertThat(hosts).containsExactly(new ExecutionTargetHostDTO(
                "10.0.0.5", nodeA, List.of("docker", "capability", "ssh"), "ssh", 2222, "ubuntu", credA, false));
    }

    @Test
    void nonRemoteConnectionTypeYieldsLocalHost() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 8080,
                List.of("http-api"), Map.of("connectionType", "http"));

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("http", "ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts).containsExactly(new ExecutionTargetHostDTO(
                "10.0.0.5", nodeA, List.of("http-api", "http"), "http", 8080, null, null, true));
    }

    @Test
    void nonRemoteMetaNotRequestedFallsBackToDelegation() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 8080,
                List.of(), Map.of("connectionType", "tcp"));

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("http", "ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts).extracting(ExecutionTargetHostDTO::connectionType).containsExactly("ssh");
    }

    @Test
    void kubernetesClusterInstancesAreSkipped() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "kubernetes-cluster", 0, List.of(), Map.of());

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts).isEmpty();
    }

    @Test
    void nodeWithoutMatchingRemoteAccessIsSkipped() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 0, List.of(), Map.of());

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("ssh"),
                nodeId -> List.of(winrm(credA, "admin", 5985)));

        assertThat(hosts).isEmpty();
    }

    @Test
    void connectionTypesAreMatchedCaseInsensitive() {
        var hosts = ExecutionTargetsSelector.forResource(nodeA, "10.0.0.6",
                List.of(winrm(credA, "admin", 5985)), Set.of("winrm"));

        assertThat(hosts).extracting(ExecutionTargetHostDTO::connectionType).containsExactly("winrm");
        assertThat(hosts.get(0).groups()).containsExactly("winrm");
    }
}
