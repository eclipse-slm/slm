package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionTargetsSelectorTest {

    private final UUID nodeA = UUID.randomUUID();
    private final UUID credA = UUID.randomUUID();

    private RemoteAccessDTOReadMinimal ssh(UUID credentialId, String user, int port) {
        return new RemoteAccessDTOReadMinimal(UUID.randomUUID(), credentialId, user, port, ConnectionType.ssh, "group/credential");
    }

    private RemoteAccessDTOReadMinimal winrm(UUID credentialId, String user, int port) {
        return new RemoteAccessDTOReadMinimal(UUID.randomUUID(), credentialId, user, port, ConnectionType.WinRM, "group/credential");
    }

    @Test
    void resourceWithoutServiceUsesRemoteAccessOfResource() {
        var hosts = ExecutionTargetsSelector.forResource(nodeA, "10.0.0.5",
                List.of(ssh(credA, "ubuntu", 22)), Set.of("ssh"));

        assertThat(hosts).containsExactly(new ExecutionTargetHostDTO(
                "10.0.0.5", nodeA, List.of("ssh"), "ssh", 22, "ubuntu", credA, "group/credential", false));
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
                "10.0.0.5", nodeA, List.of("docker", "capability", "ssh"), "ssh", 2222, "ubuntu", credA, "group/credential", false));
    }

    @Test
    void nonRemoteConnectionTypeYieldsLocalHost() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 8080,
                List.of("http-api"), Map.of("connectionType", "http"));

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("http", "ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts).containsExactly(new ExecutionTargetHostDTO(
                "10.0.0.5", nodeA, List.of("http-api", "http"), "http", 8080, null, null, null, true));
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
    private RemoteAccessDTOReadMinimal ra(String id, ConnectionType type, String user) {
        return new RemoteAccessDTOReadMinimal(UUID.fromString(id), credA, user, 22, type, "group/credential");
    }

    @Test
    void nullAndBlankConnectionTypesAreIgnored() {
        var types = new HashSet<String>(Arrays.asList(null, "", "  ", "ssh"));

        var hosts = ExecutionTargetsSelector.forResource(nodeA, "10.0.0.5", List.of(ssh(credA, "ubuntu", 22)), types);

        assertThat(hosts).extracting(ExecutionTargetHostDTO::connectionType).containsExactly("ssh");
    }

    @Test
    void multipleMatchingRemoteAccessesArePickedByConnectionTypeOrderThenId() {
        var winrm = ra("00000000-0000-0000-0000-000000000001", ConnectionType.WinRM, "winrm-user");
        var sshB = ra("00000000-0000-0000-0000-00000000000b", ConnectionType.ssh, "ssh-b");
        var sshA = ra("00000000-0000-0000-0000-00000000000a", ConnectionType.ssh, "ssh-a");

        var hosts = ExecutionTargetsSelector.forResource(nodeA, "10.0.0.5",
                List.of(winrm, sshB, sshA), Set.of("WinRM", "ssh"));
        var reversed = ExecutionTargetsSelector.forResource(nodeA, "10.0.0.5",
                List.of(sshA, sshB, winrm), Set.of("ssh", "WinRM"));

        assertThat(hosts).extracting(ExecutionTargetHostDTO::username).containsExactly("ssh-a");
        assertThat(reversed).isEqualTo(hosts);
    }

    @Test
    void groupsContainNoDuplicatesAndKeepInsertionOrder() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 0,
                List.of("ssh", "docker", "docker"), Map.of());

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts.get(0).groups()).containsExactly("ssh", "docker");
    }

    @Test
    void localHostGroupsContainNoDuplicates() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 80,
                List.of("http", "api"), Map.of("connectionType", "http"));

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("http"), nodeId -> List.of());

        assertThat(hosts.get(0).groups()).containsExactly("http", "api");
    }

    @Test
    void serviceInstanceNormalizesNullTagsAndMeta() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 0, null, null);

        assertThat(instance.tags()).isEmpty();
        assertThat(instance.meta()).isEmpty();
        assertThat(instance.cluster()).isFalse();
        assertThatThrownBy(() -> instance.tags().add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> instance.meta().put("x", "y")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void serviceInstanceCopiesTagsAndMetaDefensivelyAndDropsNulls() {
        var tags = new ArrayList<String>(Arrays.asList("a", null));
        var meta = new HashMap<String, String>();
        meta.put("k", "v");
        meta.put("n", null);

        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 0, tags, meta);
        tags.add("b");

        assertThat(instance.tags()).containsExactly("a");
        assertThat(instance.meta()).containsExactly(Map.entry("k", "v"));
    }

    @Test
    void instancesWithNullTagsAndMetaStillResolve() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 0, null, null);

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts).extracting(ExecutionTargetHostDTO::groups).containsExactly(List.of("ssh"));
    }

    @Test
    void clusterMarkedInstancesAreSkipped() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.5", 0, List.of(), Map.of(), true, null);

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts).isEmpty();
    }

    @Test
    void legacyKubernetesClusterAddressIsSkippedCaseInsensitive() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "Kubernetes-Cluster", 0, List.of(), Map.of());

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts).isEmpty();
    }

    @Test
    void hostNameEndingInClusterWithoutMarkerIsNotSkipped() {
        var instance = new ServiceInstance(UUID.randomUUID(), nodeA, "db-cluster", 0, List.of(), Map.of());

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts).extracting(ExecutionTargetHostDTO::name).containsExactly("db-cluster");
    }

    @Test
    void instancesWithoutAddressAreSkipped() {
        var blank = new ServiceInstance(UUID.randomUUID(), nodeA, " ", 0, List.of(), Map.of());
        var missing = new ServiceInstance(UUID.randomUUID(), nodeA, null, 0, List.of(), Map.of());
        var ok = new ServiceInstance(UUID.randomUUID(), nodeA, "10.0.0.7", 0, List.of(), Map.of());

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(blank, missing, ok), Set.of("ssh"),
                nodeId -> List.of(ssh(credA, "ubuntu", 22)));

        assertThat(hosts).extracting(ExecutionTargetHostDTO::name).containsExactly("10.0.0.7");
    }

    @Test
    void instancesWithoutNodeIdAreNotDelegated() {
        var instance = new ServiceInstance(UUID.randomUUID(), null, "10.0.0.5", 0, List.of(), Map.of());

        var hosts = ExecutionTargetsSelector.forServiceInstances(List.of(instance), Set.of("ssh"),
                nodeId -> {
                    throw new AssertionError("must not look up remote accesses for null node");
                });

        assertThat(hosts).isEmpty();
    }
}
