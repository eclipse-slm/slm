package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.minio.client.MinioClient;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHoster;
import org.eclipse.slm.resource_management.service.client.ProvidersApiClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.resource_management.service.client.TargetRuntimeApiClient;
import org.eclipse.slm.resource_management.common.target_runtime.ImageVariant;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntime;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.springframework.http.ResponseEntity;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.DockerComposeFile;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.codesys.CodesysDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.kubernetes.KubernetesDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.servicevendors.ServiceVendor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.HashSet;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.anyList;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class ServiceDeploymentHandlerTest {

    private AnsibleJobSubmitter ansibleJobSubmitter;
    private ServiceJobRegistry serviceJobRegistry;
    private ServiceOrderJpaRepository serviceOrderJpaRepository;
    private ServiceInstancePersistence serviceInstancePersistence;
    private ServiceInstanceEventMessageSender serviceInstanceEventMessageSender;
    private ProvidersApiClient providersApiClient;
    private ServiceDeploymentHandler serviceDeploymentHandler;
    private ServiceInstanceClientCredentialsIssuer clientCredentialsIssuer;
    private MinioClient minioClient;

    private UUID ansibleJobId;
    private UUID resourceId;
    private UUID capabilityServiceId;
    private ServiceHoster serviceHoster;
    private TargetRuntimeApiClient targetRuntimeApiClient;

    @BeforeEach
    public void initEach() {
        ansibleJobSubmitter = mock(AnsibleJobSubmitter.class);
        serviceJobRegistry = new ServiceJobRegistry(ansibleJobSubmitter, JOB_TIMEOUT_MINUTES, STALE_GRACE_MINUTES);
        minioClient = mock(MinioClient.class);
        serviceOrderJpaRepository = mock(ServiceOrderJpaRepository.class);
        serviceInstancePersistence = mock(ServiceInstancePersistence.class);
        serviceInstanceEventMessageSender = mock(ServiceInstanceEventMessageSender.class);

        var resourceManagementClientFactory = mock(ResourceManagementClientFactory.class);
        var resourceManagementClient = mock(ResourceManagementClient.class);
        providersApiClient = mock(ProvidersApiClient.class);
        when(resourceManagementClientFactory.createWithBearerTokenAuth(USER_TOKEN)).thenReturn(resourceManagementClient);
        when(resourceManagementClient.providers()).thenReturn(providersApiClient);
        targetRuntimeApiClient = mock(TargetRuntimeApiClient.class);
        when(resourceManagementClient.targetRuntimes()).thenReturn(targetRuntimeApiClient);

        resourceId = UUID.randomUUID();
        capabilityServiceId = UUID.randomUUID();
        useHoster(capability("Docker"));

        ansibleJobId = UUID.randomUUID();
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenReturn(job(ansibleJobId));

        clientCredentialsIssuer = spy(new ServiceInstanceClientCredentialsIssuer(
                () -> { throw new IllegalStateException("no Keycloak in this test"); }, () -> "https://keycloak/token"));
        serviceDeploymentHandler = new ServiceDeploymentHandler(
                serviceJobRegistry,
                resourceManagementClientFactory,
                serviceOrderJpaRepository,
                serviceInstancePersistence,
                serviceInstanceEventMessageSender,
                minioClient,
                clientCredentialsIssuer);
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

        verify(serviceInstancePersistence).create(
                deploymentJobRun.getServiceInstance(), new java.util.LinkedHashSet<>(List.of("/users/" + USER_UUID)),
                List.of());
        verify(serviceInstanceEventMessageSender).sendMessage(deploymentJobRun.getServiceInstance(),
                ServiceInstanceEventType.CREATED, Set.of("/users/" + USER_UUID));
        assertThat(deploymentJobRun.getServiceOrder().getServiceOrderResult()).isEqualTo(ServiceOrderResult.SUCCESSFULL);
        verify(serviceOrderJpaRepository).save(deploymentJobRun.getServiceOrder());
        verify(clientCredentialsIssuer, never()).deleteClient(any());
    }

    @Test
    public void instanceDeployedAsSystemBelongsToTheOwnersOfTheOrderAndTheOperatorsMayOperateIt() {
        var order = new org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder();
        order.setOnBehalfOf("approver-sub");
        order.setOwners(List.of("/groups/line-1"));
        order.setOperators(List.of("/users/agent-sa"));
        var instanceId = UUID.randomUUID();
        var instance = new org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance(
                instanceId, List.of(), Map.of(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), List.of(), List.of());
        var run = new org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun(
                "system-sub", instance, order);

        serviceDeploymentHandler.onDeploymentJobFinished(run,
                event(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL, ServiceJobRun.CORRELATION_TYPE_DEPLOY, instanceId));

        verify(serviceInstancePersistence).create(instance,
                new java.util.LinkedHashSet<>(List.of("/groups/line-1")), List.of("/users/agent-sa"));
    }

    /** The capability with one image for Python >= 3.9 and one for 2.7 / 3.6 - 3.8 on every action. */
    private DeploymentCapability capabilityWithImageVariants() {
        var capability = capability("Systemd Service");
        capability.getActions().values().forEach(action -> {
            var ansibleAction = (AnsibleAction) action;
            ansibleAction.setImage("ghcr.io/eclipse-slm/ee:1.0.0");
            ansibleAction.setImages(List.of(
                    new ImageVariant("ghcr.io/eclipse-slm/ee:1.0.0", Map.of("python", List.of(">=3.9"))),
                    new ImageVariant("ghcr.io/eclipse-slm/ee-legacy:1.0.0", Map.of("python", List.of("2.7", ">=3.6,<3.9")))));
        });
        return capability;
    }

    private void targetRuntimeWithPython(String version) {
        when(targetRuntimeApiClient.getTargetRuntime(resourceId)).thenReturn(ResponseEntity.ok(new TargetRuntime(
                resourceId, List.of(new TargetRuntime.PythonInterpreter("/usr/bin/python3", version)), "debian", "9",
                null, "armv7l", "systemd", "232", null)));
    }

    @Test
    public void deployRunsWithTheImageThatFitsTheDevice() throws Exception {
        useHoster(capabilityWithImageVariants());
        targetRuntimeWithPython("3.6.9");

        serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), dockerContainerVersion(), order());

        assertThat(verifySubmit().action().image()).isEqualTo("ghcr.io/eclipse-slm/ee-legacy:1.0.0");
    }

    @Test
    public void deployOnANewDeviceRunsWithTheDefaultImage() throws Exception {
        useHoster(capabilityWithImageVariants());
        targetRuntimeWithPython("3.13.1");

        serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), dockerContainerVersion(), order());

        assertThat(verifySubmit().action().image()).isEqualTo("ghcr.io/eclipse-slm/ee:1.0.0");
    }

    @Test
    public void deployOnAnIncompatibleDeviceIsRejected() {
        useHoster(capabilityWithImageVariants());
        targetRuntimeWithPython("3.5.3");

        assertThatThrownBy(() -> serviceDeploymentHandler.deployServiceOfferingToResource(jwt(),
                dockerContainerVersion(), order()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> {
                    assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(((ResponseStatusException) e).getReason()).contains("python 3.5.3");
                });
        verifyNoInteractions(ansibleJobSubmitter);
        verify(targetRuntimeApiClient, never()).probeTargetRuntime(any());
    }

    @Test
    public void deployOnADeviceThatIsNotProfiledIsRejectedAndStartsTheProbe() {
        useHoster(capabilityWithImageVariants());
        var notFound = mock(FeignResponseException.class);
        when(notFound.getStatusCode()).thenReturn(404);
        when(targetRuntimeApiClient.getTargetRuntime(resourceId)).thenThrow(notFound);

        assertThatThrownBy(() -> serviceDeploymentHandler.deployServiceOfferingToResource(jwt(),
                dockerContainerVersion(), order()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> {
                    assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(((ResponseStatusException) e).getReason()).contains("not profiled");
                });
        verify(targetRuntimeApiClient).probeTargetRuntime(resourceId);
        verifyNoInteractions(ansibleJobSubmitter);
    }

    @Test
    public void capabilityWithoutImageVariantsDoesNotAskForTheTargetRuntime() throws Exception {
        serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), dockerContainerVersion(), order());

        verifySubmit();
        verifyNoInteractions(targetRuntimeApiClient);
    }

    @Test
    public void deployToTransferAppAddsConfigYml() throws Exception {
        useHoster(capability("TransferApp Docker"));

        serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), dockerContainerVersion(), order());

        assertThat(verifySubmit().vars()).containsEntry("config_yml",
                Map.of("Name", "Test offering", "Description", "Short", "Version", "1.0.0"));
    }

    @Test
    public void deployKubernetesServiceOfferingToASingleHostCapability() throws Exception {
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
        // single-host capability (e.g. K3s single): no cluster kubeconfig in Vault, the playbook reads it on the host
        assertThat(captured.action().secretRefs()).isEmpty();
    }

    @Test
    public void deployToClusterRunsOnTheMembersWithTheirMemberTypeGroups() throws Exception {
        var server = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var agent = UUID.fromString("00000000-0000-0000-0000-000000000002");
        serviceHoster = clusterServiceHoster((DeploymentCapability) serviceHoster.getCapabilityService().getCapability(), capabilityServiceId,
                Map.of(agent, "k3s_agent", server, "k3s_server"));
        when(providersApiClient.getServiceHosters(any())).thenReturn(List.of(serviceHoster));
        when(ansibleJobSubmitter.submitToTargets(anyString(), any(), anyList(), any(), anyMap(), anyMap(), any(), any()))
                .thenReturn(job(ansibleJobId));
        var definition = new KubernetesDeploymentDefinition();
        definition.setManifestFile("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: test\n");

        serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), version(definition), order());

        ArgumentCaptor<List<AnsibleJobTargetDTO>> targets = ArgumentCaptor.forClass(List.class);
        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        verify(ansibleJobSubmitter).submitToTargets(eq(USER_TOKEN), action.capture(), targets.capture(), any(),
                anyMap(), anyMap(), any(), any());
        assertThat(targets.getValue()).containsExactly(AnsibleJobTargetDTO.of(server, "k3s_server"),
                AnsibleJobTargetDTO.of(agent, "k3s_agent"));
        assertThat(action.getValue().secretRefs()).containsExactly(
                new NamedSecretRef("kubernetes_cluster", "resources", "group/clusters/" + capabilityServiceId));
        verify(ansibleJobSubmitter, never()).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
    }

    @Test
    public void deployToClusterWithoutMembersIsRejected() {
        serviceHoster = clusterServiceHoster((DeploymentCapability) serviceHoster.getCapabilityService().getCapability(), capabilityServiceId,
                Map.of());
        when(providersApiClient.getServiceHosters(any())).thenReturn(List.of(serviceHoster));
        var definition = new KubernetesDeploymentDefinition();
        definition.setManifestFile("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: test\n");

        assertThatThrownBy(() -> serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), version(definition), order()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(ansibleJobSubmitter);
    }

    /** Like slm-dc-k8s: the DEPLOY playbook runs on localhost and only talks to the cluster's API (http). */
    private void deployActionsUseHttpOnly(DeploymentCapability capability) {
        capability.getActions().values().forEach(action -> action.setConnectionTypes(new HashSet<>(Set.of(ConnectionType.http))));
    }

    @Test
    public void deployToClusterWithAnHttpOnlyActionRunsOnLocalhost() throws Exception {
        var capability = (DeploymentCapability) serviceHoster.getCapabilityService().getCapability();
        deployActionsUseHttpOnly(capability);
        serviceHoster = clusterServiceHoster(capability, capabilityServiceId,
                Map.of(UUID.randomUUID(), "k8s_master", UUID.randomUUID(), "k8s_node"));
        when(providersApiClient.getServiceHosters(any())).thenReturn(List.of(serviceHoster));
        when(ansibleJobSubmitter.submitToTargets(anyString(), any(), anyList(), any(), anyMap(), anyMap(), any(), any()))
                .thenReturn(job(ansibleJobId));
        var definition = new KubernetesDeploymentDefinition();
        definition.setManifestFile("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: test\n");

        serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), version(definition), order());

        ArgumentCaptor<List<AnsibleJobTargetDTO>> targets = ArgumentCaptor.forClass(List.class);
        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        verify(ansibleJobSubmitter).submitToTargets(eq(USER_TOKEN), action.capture(), targets.capture(), any(),
                anyMap(), anyMap(), any(), any());
        assertThat(targets.getValue()).isEmpty();
        assertThat(action.getValue().secretRefs()).containsExactly(
                new NamedSecretRef("kubernetes_cluster", "resources", "group/clusters/" + capabilityServiceId));
    }

    @Test
    public void deployToAnExistingClusterWithoutMembersAndAnHttpOnlyActionRunsOnLocalhost() throws Exception {
        var capability = (DeploymentCapability) serviceHoster.getCapabilityService().getCapability();
        deployActionsUseHttpOnly(capability);
        serviceHoster = clusterServiceHoster(capability, capabilityServiceId, Map.of());
        when(providersApiClient.getServiceHosters(any())).thenReturn(List.of(serviceHoster));
        when(ansibleJobSubmitter.submitToTargets(anyString(), any(), anyList(), any(), anyMap(), anyMap(), any(), any()))
                .thenReturn(job(ansibleJobId));
        var definition = new KubernetesDeploymentDefinition();
        definition.setManifestFile("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: test\n");

        serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), version(definition), order());

        verify(ansibleJobSubmitter).submitToTargets(eq(USER_TOKEN), any(), eq(List.of()), any(), anyMap(), anyMap(),
                any(), any());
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
        verifyNoInteractions(serviceInstancePersistence, serviceInstanceEventMessageSender);        // the client issued for the instance that never came to be is removed again
        verify(clientCredentialsIssuer).deleteClient(deploymentJobRun.getServiceInstanceId());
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

    private ServiceOfferingVersion versionWithClientSecret() {
        var version = dockerContainerVersion();
        version.setServiceOptionCategories(List.of(new ServiceOptionCategory(0L, "Access", List.of(
                new ServiceOption("app", "SLM_SECRET", "SLM_SECRET", "", ServiceOptionType.ENVIRONMENT_VARIABLE,
                        "SLM_CLIENT_SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, false, false)))));
        doReturn("issued-secret").when(clientCredentialsIssuer).issueSecret(any(), any());
        doNothing().when(clientCredentialsIssuer).deleteClient(any());
        return version;
    }

    private ServiceOrder orderWithClientSecret() {
        var order = order();
        order.setServiceInstanceId(UUID.randomUUID());
        order.setServiceOptionValues(new java.util.ArrayList<>(List.of(
                new ServiceOptionValue("app|SLM_SECRET", "SLM_CLIENT_SECRET"))));
        return order;
    }

    @Test
    public void clientIssuedForARejectedJobIsDeleted() {
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(404, AnsibleJobErrorCode.RESOURCE_NOT_FOUND));
        var version = versionWithClientSecret();
        var order = orderWithClientSecret();

        assertThatThrownBy(() -> serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), version, order))
                .isInstanceOf(ResponseStatusException.class);

        verify(clientCredentialsIssuer).deleteClient(order.getServiceInstanceId());
    }

    @Test
    public void clientOfARunningDeploymentIsKeptIfASecondOneIsRejected() throws Exception {
        var version = versionWithClientSecret();
        var order = orderWithClientSecret();
        serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), version, order);

        assertThatThrownBy(() -> serviceDeploymentHandler.deployServiceOfferingToResource(jwt(), version, order))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(clientCredentialsIssuer, never()).deleteClient(any());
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
