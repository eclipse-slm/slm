package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.consul.client.ConsulClient;
import org.eclipse.slm.common.consul.client.ConsulClientFactory;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHoster;
import org.eclipse.slm.resource_management.service.client.ProvidersApiClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.DockerComposeFile;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancesConsulClient;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.codesys.CodesysDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class ServiceDeploymentHandlerTest {

    private AnsibleJobSubmitter ansibleJobSubmitter;
    private ServiceJobRegistry serviceJobRegistry;
    private KeycloakAdminClient keycloakAdminClient;
    private ServiceOrderJpaRepository serviceOrderJpaRepository;
    private ServiceInstancesConsulClient serviceInstancesConsulClient;
    private ServiceInstanceEventMessageSender serviceInstanceEventMessageSender;
    private ProvidersApiClient providersApiClient;
    private ServiceDeploymentHandler serviceDeploymentHandler;
    private MinioClient minioClient;

    private UUID ansibleJobId;
    private UUID resourceId;
    private UUID capabilityServiceId;
    private ServiceHoster serviceHoster;

    @BeforeEach
    public void initEach() {
        ansibleJobSubmitter = mock(AnsibleJobSubmitter.class);
        serviceJobRegistry = new ServiceJobRegistry(ansibleJobSubmitter, JOB_TIMEOUT_MINUTES, STALE_GRACE_MINUTES);
        keycloakAdminClient = mock(KeycloakAdminClient.class);
        minioClient = mock(MinioClient.class);
        serviceOrderJpaRepository = mock(ServiceOrderJpaRepository.class);
        serviceInstancesConsulClient = mock(ServiceInstancesConsulClient.class);
        serviceInstanceEventMessageSender = mock(ServiceInstanceEventMessageSender.class);

        var consulClientFactory = mock(ConsulClientFactory.class);
        when(consulClientFactory.createAdminClient()).thenReturn(mock(ConsulClient.class));
        var resourceManagementClientFactory = mock(ResourceManagementClientFactory.class);
        var resourceManagementClient = mock(ResourceManagementClient.class);
        providersApiClient = mock(ProvidersApiClient.class);
        when(resourceManagementClientFactory.createWithBearerTokenAuth(USER_TOKEN)).thenReturn(resourceManagementClient);
        when(resourceManagementClient.providers()).thenReturn(providersApiClient);

        resourceId = UUID.randomUUID();
        capabilityServiceId = UUID.randomUUID();
        useHoster(capability("Docker"));

        ansibleJobId = UUID.randomUUID();
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenReturn(job(ansibleJobId));

        serviceDeploymentHandler = new ServiceDeploymentHandler(
                serviceJobRegistry,
                consulClientFactory,
                keycloakAdminClient,
                resourceManagementClientFactory,
                serviceOrderJpaRepository,
                serviceInstancesConsulClient,
                serviceInstanceEventMessageSender,
                minioClient);
    }

    private void useHoster(DeploymentCapability capability) {
        serviceHoster = serviceHoster(capability, resourceId, capabilityServiceId);
        when(providersApiClient.getServiceHosters(any())).thenReturn(List.of(serviceHoster));
    }

    private ServiceOfferingVersion version(org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition definition) {
        var serviceOffering = new ServiceOffering(UUID.randomUUID());
        serviceOffering.setName("Test offering");
        serviceOffering.setShortDescription("Short");
        var vendor = new ServiceVendor(UUID.randomUUID());
        serviceOffering.setServiceVendor(vendor);
        return new ServiceOfferingVersion(UUID.randomUUID(), serviceOffering, "1.0.0", definition);
    }

    private ServiceOfferingVersion dockerContainerVersion() {
        var definition = new DockerContainerDeploymentDefinition();
        definition.setImageRepository("nginx");
        definition.setImageTag("latest");
        return version(definition);
    }

    private ServiceOrder order() {
        var order = new ServiceOrder();
        order.setDeploymentCapabilityServiceId(capabilityServiceId);
        return order;
    }

    @SuppressWarnings("unchecked")
    private Captured verifySubmit() {
        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, String>> secretVars = ArgumentCaptor.forClass(Map.class);
        var correlation = ArgumentCaptor.forClass(JobCorrelation.class);
        verify(ansibleJobSubmitter).submit(eq(USER_TOKEN), action.capture(), eq(resourceId),
                eq(serviceHoster.getCapabilityService().getServiceName()), vars.capture(), secretVars.capture(),
                correlation.capture());
        return new Captured(action.getValue(), vars.getValue(), secretVars.getValue(), correlation.getValue());
    }

    private record Captured(AnsibleActionDTO action, Map<String, Object> vars, Map<String, String> secretVars,
                            JobCorrelation correlation) {
    }

    @Test
    @DisplayName("Deploy Docker Container service offering")
    public void deployDockerContainerServiceOffering() throws Exception {
        var serviceOfferingVersion = dockerContainerVersion();
        var repositoryId = UUID.randomUUID();
        serviceOfferingVersion.setServiceRepositories(List.of(repositoryId));

        var deploymentJobRun = serviceDeploymentHandler
                .deployServiceOfferingToResource(jwt(), serviceOfferingVersion, order());
        var serviceId = deploymentJobRun.getServiceInstance().getId();

        var captured = verifySubmit();
        assertThat(captured.action().playbook()).isEqualTo("deploy.yml");
        assertThat(captured.correlation()).isEqualTo(new JobCorrelation("SERVICE_DEPLOY", serviceId.toString()));
        assertThat(captured.vars()).containsOnlyKeys("service_id", "service_name", "supported_connection_types",
                "docker_compose_file");
        assertThat(captured.secretVars()).isEmpty();
        assertThat(captured.action().secretRefs()).containsExactly(new NamedSecretRef("docker_registry_0",
                "service-repositories", "vendor_" + serviceOfferingVersion.getServiceOffering().getServiceVendor().getId()
                + "/" + repositoryId));
        assertThat(captured.vars()).containsEntry("service_id", serviceId.toString())
                .containsEntry("service_name", serviceHoster.getCapabilityService().getServiceName())
                .containsEntry("supported_connection_types", List.of("ssh", "winssh"));
        assertThat(captured.vars().get("docker_compose_file")).isInstanceOf(DockerComposeFile.class);

        assertThat(deploymentJobRun.getUserUuid()).isEqualTo(USER_UUID);
        assertThat(deploymentJobRun.getAnsibleJobId()).isEqualTo(ansibleJobId);
        assertThat(deploymentJobRun.getServiceInstance().getResourceId()).isEqualTo(resourceId);
        assertThat(deploymentJobRun.getServiceInstance().getCapabilityServiceId()).isEqualTo(capabilityServiceId);
        assertThat(serviceJobRegistry.find("SERVICE_DEPLOY:" + serviceId)).containsSame(deploymentJobRun);

        serviceDeploymentHandler.onDeploymentJobFinished(deploymentJobRun,
                event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, ServiceJobRun.CORRELATION_TYPE_DEPLOY, serviceId));

        verify(keycloakAdminClient).createRealmRoleAndAssignToUser(USER_UUID, "service_" + serviceId);
        verify(serviceInstancesConsulClient).registerConsulServiceForServiceInstance(
                deploymentJobRun.getServiceInstance(), "/users/" + USER_UUID);
        verify(serviceInstanceEventMessageSender).sendMessage(deploymentJobRun.getServiceInstance(),
                ServiceInstanceEventType.CREATED);
        assertThat(deploymentJobRun.getServiceOrder().getServiceOrderResult()).isEqualTo(ServiceOrderResult.SUCCESSFULL);
        verify(serviceOrderJpaRepository).save(deploymentJobRun.getServiceOrder());
    }

    @Test
    public void deployToTransferAppAddsConfigYml() throws Exception {
        useHoster(capability("TransferApp Docker"));

        serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), dockerContainerVersion(), order());

        assertThat(verifySubmit().vars()).containsEntry("config_yml",
                Map.of("Name", "Test offering", "Description", "Short", "Version", "1.0.0"));
    }

    @Test
    public void deployKubernetesServiceOffering() throws Exception {
        var definition = new KubernetesDeploymentDefinition();
        definition.setManifestFile("""
                apiVersion: v1
                kind: ConfigMap
                metadata:
                  name: test
                data:
                  key: value
                """);
        var order = order();

        var deploymentJobRun = serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), version(definition), order);
        var serviceId = deploymentJobRun.getServiceInstance().getId();

        var captured = verifySubmit();
        assertThat(captured.correlation()).isEqualTo(new JobCorrelation("SERVICE_DEPLOY", serviceId.toString()));
        assertThat(captured.vars()).containsOnlyKeys("resource_id", "service_id", "service_name",
                "supported_connection_types", "manifest_file");
        // unchanged playbook variable contract: resource_id is the id of the deployment capability service
        assertThat(captured.vars()).containsEntry("resource_id", capabilityServiceId.toString())
                .containsEntry("service_id", serviceId.toString());
        assertThat(captured.vars().get("manifest_file")).asString().contains("ConfigMap");
        // the kubeconfig of the cluster is handed over as secret reference (Vault resources/<cluster id>)
        assertThat(captured.action().secretRefs()).containsExactly(
                new NamedSecretRef("kubernetes_cluster", "resources", capabilityServiceId.toString()));
    }

    @Test
    public void deployCodesysServiceOffering() throws Exception {
        var definition = new CodesysDeploymentDefinition();
        definition.setApplicationPath("/apps/app.project");
        when(minioClient.getPresignedGetUrl(eq("slm"), eq("/apps/app.project"), any()))
                .thenReturn("https://minio.example/slm/apps/app.project?X-Amz-Signature=abc");

        var deploymentJobRun = serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), version(definition), order());

        var captured = verifySubmit();
        assertThat(captured.vars()).containsOnlyKeys("service_id", "service_name", "supported_connection_types");
        assertThat(captured.secretVars()).containsOnlyKeys("application_url")
                .containsEntry("application_url", "https://minio.example/slm/apps/app.project?X-Amz-Signature=abc");
        assertThat(captured.vars()).doesNotContainKey("application_url")
                .containsEntry("service_id", deploymentJobRun.getServiceInstance().getId().toString());
    }

    @Test
    public void failedJobFailsTheOrderWithoutCreatingTheServiceInstance() throws Exception {
        var deploymentJobRun = serviceDeploymentHandler
                .deployServiceOfferingToResource(jwt(), dockerContainerVersion(), order());

        serviceDeploymentHandler.onDeploymentJobFinished(deploymentJobRun, event(ansibleJobId, AnsibleJobStatus.FAILED,
                ServiceJobRun.CORRELATION_TYPE_DEPLOY, deploymentJobRun.getServiceInstanceId()));

        assertThat(deploymentJobRun.getServiceOrder().getServiceOrderResult()).isEqualTo(ServiceOrderResult.FAILED);
        verify(serviceOrderJpaRepository).save(deploymentJobRun.getServiceOrder());
        verifyNoInteractions(keycloakAdminClient, serviceInstancesConsulClient, serviceInstanceEventMessageSender);
    }

    @Test
    public void rejectedJobIsAnsweredWithMappedStatusAndNotRegistered() {
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(404, AnsibleJobErrorCode.RESOURCE_NOT_FOUND));
        var order = order();

        assertThatThrownBy(() -> serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), dockerContainerVersion(), order))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(serviceJobRegistry.find("SERVICE_DEPLOY:" + order.getServiceInstanceId())).isEmpty();
        verify(serviceOrderJpaRepository, never()).save(any());
    }

    @Test
    public void unknownOutcomeIsAcceptedAndKeepsTheRun() throws Exception {
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(0, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));

        var deploymentJobRun = serviceDeploymentHandler
                .deployServiceOfferingToResource(jwt(), dockerContainerVersion(), order());

        verify(ansibleJobSubmitter, times(1)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
        assertThat(deploymentJobRun.getAnsibleJobId()).isNull();
        assertThat(serviceJobRegistry.find(deploymentJobRun.getKey())).containsSame(deploymentJobRun);
    }
}
