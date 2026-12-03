package org.eclipse.slm.resource_management.common.execution_targets;

import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.model.catalog.CatalogRegistration;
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

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ExecutionTargetsConsulLookupIT {

    @Container
    private static final ConsulTestContainer consul = new ConsulTestContainer();

    private static final String TEST_GROUP_ID = "/users/" + UUID.randomUUID();
    private static final UUID resourceId = UUID.randomUUID();
    private static final UUID serviceId = UUID.randomUUID();
    private static final UUID credentialId = UUID.randomUUID();
    private static final String SERVICE_NAME = "docker-it-" + serviceId;
    private static ConsulClient consulClient;

    @BeforeAll
    static void setUp() throws Exception {
        consulClient = ConsulTestClientFactory.getConsulClient(consul);
        new ConsulTestContainerInitializer(consul, false).initUserGroup(TEST_GROUP_ID);
        var resource = new BasicResource(resourceId, "test-host", "10.1.2.3");
        new ResourcesConsulClient(consulClient).addResource(resource, TEST_GROUP_ID);
        new RemoteAccessConsulClient(consulClient).addRemoteAccess(
                new RemoteAccessCreateDTO(TEST_GROUP_ID, credentialId, "ubuntu", 22, ConnectionType.ssh), resourceId);
        consulClient.services().registerService(resourceId, CatalogRegistration.Service.builder(SERVICE_NAME)
                .id(serviceId.toString())
                .address("10.9.9.9")
                .port(2375)
                .tags(List.of("docker"))
                .meta(Map.of("version", "27"))
                .build());
    }

    @Test
    void resolvesResourceViaConsul() {
        var lookups = ConsulExecutionTargetsLookups.from(consulClient);

        var result = new ExecutionTargetsResolver().resolve(
                ExecutionTargetsRequestDTO.ofResource(resourceId, null, Set.of("ssh")), lookups);

        assertThat(result.hosts()).hasSize(1);
        assertThat(result.hosts().get(0).name()).isEqualTo("10.1.2.3");
        assertThat(result.hosts().get(0).username()).isEqualTo("ubuntu");
        assertThat(result.hosts().get(0).port()).isEqualTo(22);
    }

    @Test
    void mapsServiceInstancesAndDelegatesToNodeRemoteAccess() {
        var lookups = ConsulExecutionTargetsLookups.from(consulClient);

        var instances = lookups.serviceInstances(SERVICE_NAME);
        assertThat(instances).hasSize(1);
        var instance = instances.get(0);
        assertThat(instance.serviceId()).isEqualTo(serviceId);
        assertThat(instance.nodeId()).isEqualTo(resourceId);
        assertThat(instance.address()).as("ServiceAddress preferred over node address").isEqualTo("10.9.9.9");
        assertThat(instance.port()).isEqualTo(2375);
        assertThat(instance.tags()).containsExactly("docker");
        assertThat(instance.meta()).containsEntry("version", "27");
        assertThat(instance.cluster()).isFalse();

        var result = new ExecutionTargetsResolver().resolve(
                ExecutionTargetsRequestDTO.ofResource(resourceId, SERVICE_NAME, Set.of("ssh")), lookups);

        assertThat(result.capabilityServiceId()).isEqualTo(serviceId);
        assertThat(result.serviceMeta()).containsEntry("version", "27");
        assertThat(result.capabilitySecrets()).isEqualTo(new VaultSecretRefDTO("capabilities", serviceId.toString()));
        assertThat(result.hosts()).containsExactly(new ExecutionTargetHostDTO(
                "10.9.9.9", resourceId, List.of("docker", "ssh"), "ssh", 22, "ubuntu", credentialId, false));
    }
}
