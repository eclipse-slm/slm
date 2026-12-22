package org.eclipse.slm.service_management.features.service_deployment.impl.undeployment;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHoster;
import org.eclipse.slm.resource_management.service.client.ProvidersApiClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.anyList;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ServiceUndeploymentHandlerTest {

    private AnsibleJobSubmitter ansibleJobSubmitter;
    private ServiceJobRegistry serviceJobRegistry;
    private ServiceOfferingVersionHandler serviceOfferingVersionHandler;
    private ServiceInstancePersistence serviceInstancePersistence;
    private ServiceInstanceEventMessageSender serviceInstanceEventMessageSender;
    private ServiceUndeploymentHandler serviceUndeploymentHandler;
    private org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer clientCredentialsIssuer;

    private UUID ansibleJobId;
    private ServiceHoster serviceHoster;
    private ServiceInstance serviceInstance;
    private ServiceOffering serviceOffering;

    private ProvidersApiClient providersApiClient;

    @BeforeEach
    void setUp() {
        ansibleJobSubmitter = mock(AnsibleJobSubmitter.class);
        serviceJobRegistry = new ServiceJobRegistry(ansibleJobSubmitter, JOB_TIMEOUT_MINUTES, STALE_GRACE_MINUTES);
        serviceOfferingVersionHandler = mock(ServiceOfferingVersionHandler.class);
        serviceInstancePersistence = mock(ServiceInstancePersistence.class);
        serviceInstanceEventMessageSender = mock(ServiceInstanceEventMessageSender.class);

        var resourceManagementClientFactory = mock(ResourceManagementClientFactory.class);
        var resourceManagementClient = mock(ResourceManagementClient.class);
        providersApiClient = mock(ProvidersApiClient.class);
        when(resourceManagementClientFactory.createWithBearerTokenAuth(USER_TOKEN)).thenReturn(resourceManagementClient);
        when(resourceManagementClient.providers()).thenReturn(providersApiClient);
        var capabilityServiceId = UUID.randomUUID();
        serviceHoster = serviceHoster(capability("Docker"), UUID.randomUUID(), capabilityServiceId);
        when(providersApiClient.getServiceHosters(any())).thenReturn(List.of(serviceHoster));

        serviceOffering = new ServiceOffering(UUID.randomUUID());
        serviceInstance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                capabilityServiceId, serviceOffering.getId(), UUID.randomUUID(), new ArrayList<>(), new ArrayList<>());

        ansibleJobId = UUID.randomUUID();
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenReturn(job(ansibleJobId));

        clientCredentialsIssuer = spy(new org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer(
                () -> { throw new IllegalStateException("no Keycloak in this test"); }, () -> "https://keycloak/token"));
        serviceUndeploymentHandler = new ServiceUndeploymentHandler(serviceJobRegistry,
                resourceManagementClientFactory, serviceOfferingVersionHandler, serviceInstancePersistence,
                serviceInstanceEventMessageSender,
                clientCredentialsIssuer,
                mock(org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository.class));
    }

    private void offeringVersion(org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition definition)
            throws Exception {
        var version = new ServiceOfferingVersion(serviceInstance.getServiceOfferingVersionId(), serviceOffering, "1.0.0",
                definition);
        when(serviceOfferingVersionHandler.getServiceOfferingVersionById(serviceOffering.getId(), version.getId()))
                .thenReturn(version);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> verifySubmitAndGetVars() {
        return verifySubmit().vars();
    }

    private record Submitted(Map<String, Object> vars, AnsibleActionDTO action) {
    }

    @SuppressWarnings("unchecked")
    private Submitted verifySubmit() {
        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        var correlation = ArgumentCaptor.forClass(JobCorrelation.class);
        verify(ansibleJobSubmitter).submit(eq(USER_TOKEN), action.capture(), eq(serviceInstance.getResourceId()),
                eq(serviceHoster.getCapabilityService().getServiceName()), vars.capture(), eq(Map.of()),
                correlation.capture());
        assertThat(action.getValue().playbook()).isEqualTo("undeploy.yml");
        assertThat(correlation.getValue())
                .isEqualTo(new JobCorrelation("SERVICE_UNDEPLOY", serviceInstance.getId().toString()));
        return new Submitted(vars.getValue(), action.getValue());
    }

    @Test
    void undeployDockerSubmitsJobForResourceOfServiceInstance() throws Exception {
        offeringVersion(new DockerContainerDeploymentDefinition());

        serviceUndeploymentHandler.deleteService(jwt(), serviceInstance);

        var vars = verifySubmitAndGetVars();
        assertThat(vars).containsOnlyKeys("service_id", "service_name", "supported_connection_types");
        assertThat(vars).containsEntry("service_id", serviceInstance.getId().toString())
                .containsEntry("supported_connection_types", List.of("ssh", "winssh"));
        var run = serviceJobRegistry.find("SERVICE_UNDEPLOY:" + serviceInstance.getId());
        assertThat(run).get().isInstanceOfSatisfying(UndeploymentJobRun.class, r -> {
            assertThat(r.getUserUuid()).isEqualTo(USER_UUID);
            assertThat(r.getResourceId()).isEqualTo(serviceInstance.getResourceId());
            assertThat(r.getAnsibleJobId()).isEqualTo(ansibleJobId);
        });
    }

    @Test
    void undeployKubernetesFromASingleHostCapabilityAddsManifestFileWithoutClusterSecret() throws Exception {
        var definition = new KubernetesDeploymentDefinition();
        definition.setManifestFile("kind: ConfigMap");
        offeringVersion(definition);

        serviceUndeploymentHandler.deleteService(jwt(), serviceInstance);

        var submitted = verifySubmit();
        assertThat(submitted.vars()).containsEntry("manifest_file", "kind: ConfigMap");
        // single-host capability: no cluster kubeconfig in Vault, the playbook reads it on the host
        assertThat(submitted.action().secretRefs()).isEmpty();
    }

    @Test
    void undeployFromClusterRunsOnTheMembersWithTheirMemberTypeGroups() throws Exception {
        var manager = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var worker = UUID.fromString("00000000-0000-0000-0000-000000000002");
        serviceHoster = clusterServiceHoster(capability("Docker Swarm"), serviceInstance.getCapabilityServiceId(),
                Map.of(worker, "docker_worker", manager, "docker_manager"));
        when(providersApiClient.getServiceHosters(any())).thenReturn(List.of(serviceHoster));
        when(ansibleJobSubmitter.submitToTargets(anyString(), any(), anyList(), any(), anyMap(), anyMap(), any(), any()))
                .thenReturn(job(ansibleJobId));
        offeringVersion(new KubernetesDeploymentDefinition());

        serviceUndeploymentHandler.deleteService(jwt(), serviceInstance);

        ArgumentCaptor<List<AnsibleJobTargetDTO>> targets = ArgumentCaptor.forClass(List.class);
        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        verify(ansibleJobSubmitter).submitToTargets(eq(USER_TOKEN), action.capture(), targets.capture(), any(), anyMap(),
                anyMap(), any(), any());
        assertThat(targets.getValue()).containsExactly(AnsibleJobTargetDTO.of(manager, "docker_manager"),
                AnsibleJobTargetDTO.of(worker, "docker_worker"));
        // the kubeconfig of the cluster (= service hoster) is handed over as secret reference
        assertThat(action.getValue().secretRefs()).containsExactly(new NamedSecretRef("kubernetes_cluster", "resources",
                "group/clusters/" + serviceInstance.getCapabilityServiceId()));
    }

    @Test
    void successfulJobRemovesDbRepresentation() throws Exception {
        var ownerGroups = Set.of("/owner-group");
        when(serviceInstancePersistence.getByIdUnfiltered(serviceInstance.getId())).thenReturn(Optional.of(serviceInstance));
        when(serviceInstancePersistence.getOwnerGroups(serviceInstance.getId())).thenReturn(ownerGroups);
        var run = new UndeploymentJobRun(USER_UUID, serviceInstance.getId(), serviceInstance.getResourceId());

        serviceUndeploymentHandler.onUndeploymentJobFinished(run, event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, serviceInstance.getId()));

        verify(serviceInstancePersistence).delete(serviceInstance.getId());
        verify(serviceInstanceEventMessageSender).sendMessage(serviceInstance, ServiceInstanceEventType.DELETED, ownerGroups);
        // the instance is gone, so is its Keycloak client
        verify(clientCredentialsIssuer).deleteClient(serviceInstance.getId());
    }

    @Test
    void failedJobIsOnlyLogged() {
        var run = new UndeploymentJobRun(USER_UUID, serviceInstance.getId(), serviceInstance.getResourceId());

        serviceUndeploymentHandler.onUndeploymentJobFinished(run, event(ansibleJobId, AnsibleJobStatus.FAILED,
                ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, serviceInstance.getId()));

        verifyNoInteractions(serviceInstancePersistence, serviceInstanceEventMessageSender);
        // the instance still exists (and runs): its Keycloak client must stay
        verify(clientCredentialsIssuer, never()).deleteClient(any());
    }
}
