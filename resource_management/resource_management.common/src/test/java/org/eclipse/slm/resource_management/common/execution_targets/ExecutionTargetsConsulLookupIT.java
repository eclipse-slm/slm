package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.testing.containers.ConsulTestContainer;
import org.eclipse.slm.common.consul.testing.utils.ConsulTestClientFactory;
import org.eclipse.slm.common.consul.testing.utils.ConsulTestContainerInitializer;
import org.eclipse.slm.resource_management.common.adapters.RemoteAccessConsulClient;
import org.eclipse.slm.resource_management.common.adapters.ResourcesConsulClient;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessCreateDTO;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ExecutionTargetsConsulLookupIT {

    @Container
    private static final ConsulTestContainer consul = new ConsulTestContainer();

    private static final String TEST_GROUP_ID = "/users/" + UUID.randomUUID();
    private static final UUID resourceId = UUID.randomUUID();
    private static ConsulClient consulClient;

    @BeforeAll
    static void setUp() throws Exception {
        consulClient = ConsulTestClientFactory.getConsulClient(consul);
        new ConsulTestContainerInitializer(consul, false).initUserGroup(TEST_GROUP_ID);
        var resource = new BasicResource(resourceId, "test-host", "10.1.2.3");
        new ResourcesConsulClient(consulClient).addResource(resource, TEST_GROUP_ID);
        new RemoteAccessConsulClient(consulClient).addRemoteAccess(
                new RemoteAccessCreateDTO(TEST_GROUP_ID, UUID.randomUUID(), "ubuntu", 22, ConnectionType.ssh), resourceId);
    }

    @Test
    void resolvesResourceViaConsul() {
        var lookups = ExecutionTargetsRestController.consulLookups(
                new ResourcesConsulClient(consulClient), new RemoteAccessConsulClient(consulClient), consulClient);

        var result = new ExecutionTargetsResolver().resolve(
                new ExecutionTargetsRequestDTO(resourceId, null, Set.of("ssh")), lookups);

        assertThat(result.hosts()).hasSize(1);
        assertThat(result.hosts().get(0).name()).isEqualTo("10.1.2.3");
        assertThat(result.hosts().get(0).username()).isEqualTo("ubuntu");
        assertThat(result.hosts().get(0).port()).isEqualTo(22);
    }
}
