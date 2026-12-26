package org.eclipse.slm.service_management.features.service_deployment.impl.update;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.providers.ServiceHoster;
import org.eclipse.slm.resource_management.service.client.ProvidersApiClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClient;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose.DockerComposeFile;
import org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstanceEventMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValueType;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceUpdateHandlerTest {

    private AnsibleJobSubmitter ansibleJobSubmitter;
    private ServiceJobRegistry serviceJobRegistry;
    private ServiceOrderJpaRepository serviceOrderJpaRepository;
    private ServiceInstancePersistence serviceInstancePersistence;
    private ServiceInstanceEventMessageSender serviceInstanceEventMessageSender;
    private ServiceUpdateHandler serviceUpdateHandler;
    private ServiceInstanceClientCredentialsIssuer clientCredentialsIssuer;

    private UUID ansibleJobId;
    private UUID hosterResourceId;
    private UUID capabilityServiceId;
    private ServiceHoster serviceHoster;
    private ServiceInstance serviceInstance;
    private ServiceOfferingVersion targetVersion;
    private org.eclipse.slm.common.minio.client.MinioClient minioClient;
    private ResourceManagementClientFactory resourceManagementClientFactory;

    @BeforeEach
    void setUp() {
        ansibleJobSubmitter = mock(AnsibleJobSubmitter.class);
        minioClient = mock(org.eclipse.slm.common.minio.client.MinioClient.class);
        serviceJobRegistry = new ServiceJobRegistry(ansibleJobSubmitter, JOB_TIMEOUT_MINUTES, STALE_GRACE_MINUTES);
        serviceOrderJpaRepository = mock(ServiceOrderJpaRepository.class);
        serviceInstancePersistence = mock(ServiceInstancePersistence.class);
        serviceInstanceEventMessageSender = mock(ServiceInstanceEventMessageSender.class);

        resourceManagementClientFactory = mock(ResourceManagementClientFactory.class);
        var resourceManagementClient = mock(ResourceManagementClient.class);
        var providersApiClient = mock(ProvidersApiClient.class);
        when(resourceManagementClientFactory.createWithBearerTokenAuth(USER_TOKEN)).thenReturn(resourceManagementClient);
        when(resourceManagementClient.providers()).thenReturn(providersApiClient);
        hosterResourceId = UUID.randomUUID();
        capabilityServiceId = UUID.randomUUID();
        serviceHoster = serviceHoster(capability("Docker"), hosterResourceId, capabilityServiceId);
        when(providersApiClient.getServiceHosters(any())).thenReturn(List.of(serviceHoster));

        var serviceOffering = new ServiceOffering(UUID.randomUUID());
        var definition = new DockerContainerDeploymentDefinition();
        definition.setImageRepository("nginx");
        definition.setImageTag("2");
        targetVersion = new ServiceOfferingVersion(UUID.randomUUID(), serviceOffering, "2.0.0", definition);
        // resource id of the instance deliberately differs from the hoster's: update uses the instance's
        serviceInstance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                capabilityServiceId, serviceOffering.getId(), UUID.randomUUID(), new ArrayList<>(), new ArrayList<>());

        var latestOrder = new ServiceOrder();
        latestOrder.setServiceInstanceId(serviceInstance.getId());
        latestOrder.setDeploymentCapabilityServiceId(capabilityServiceId);
        latestOrder.setServiceOrderResult(ServiceOrderResult.SUCCESSFULL);
        when(serviceOrderJpaRepository.findByServiceInstanceId(serviceInstance.getId())).thenReturn(List.of(latestOrder));

        ansibleJobId = UUID.randomUUID();
        when(ansibleJobSubmitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenReturn(job(ansibleJobId));
        // a job the service account runs for a user (rollback) carries that user, see ServiceJobRun.onBehalfOf
        when(ansibleJobSubmitter.submitToTargets(anyString(), any(), org.mockito.ArgumentMatchers.anyList(), any(),
                anyMap(), anyMap(), any(), any(), any())).thenReturn(job(ansibleJobId));

        clientCredentialsIssuer = spy(new ServiceInstanceClientCredentialsIssuer(
                () -> { throw new IllegalStateException("no Keycloak in this test"); }, () -> "https://keycloak/token"));
        serviceUpdateHandler = new ServiceUpdateHandler(serviceJobRegistry,
                resourceManagementClientFactory, serviceOrderJpaRepository, serviceInstancePersistence,
                serviceInstanceEventMessageSender,
                clientCredentialsIssuer, minioClient);
    }

    @Test
    @SuppressWarnings("unchecked")
    void fileArchiveUpdateGetsVariablesOfTargetVersionWithFreshUrl() throws Exception {
        var archive = new org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive.FileArchiveDeploymentDefinition();
        archive.setArchivePath("offerings/x/1.0.0/app.tar.gz");
        archive.setArchiveFilename("app.tar.gz");
        archive.setArchiveType("tar.gz");
        archive.setSha256("abc123");
        // an offering variable must not override a core value
        archive.setVariables(Map.of("service_id", "evil"));
        var archiveVersion = new ServiceOfferingVersion(UUID.randomUUID(), targetVersion.getServiceOffering(), "1.0.0", archive);
        when(minioClient.getPresignedGetUrl(eq("slm"), eq("offerings/x/1.0.0/app.tar.gz"), any()))
                .thenReturn("https://minio/signed");

        serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, archiveVersion);

        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, String>> secretVars = ArgumentCaptor.forClass(Map.class);
        verify(ansibleJobSubmitter).submit(eq(USER_TOKEN), any(), eq(serviceInstance.getResourceId()), anyString(),
                vars.capture(), secretVars.capture(), any());
        assertThat(vars.getValue()).containsEntry("artifact_sha256", "abc123")
                .containsEntry("service_version", "1.0.0").doesNotContainKey("docker_compose_file");
        assertThat(secretVars.getValue()).containsEntry("artifact_url", "https://minio/signed");
        assertThat(vars.getValue()).containsEntry("service_id", serviceInstance.getId().toString())
                .containsEntry("resource_id", serviceInstance.getResourceId().toString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateSubmitsJobForResourceOfServiceInstance() throws Exception {
        var updateJobRun = serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion);

        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        var correlation = ArgumentCaptor.forClass(JobCorrelation.class);
        verify(ansibleJobSubmitter).submit(eq(USER_TOKEN), action.capture(), eq(serviceInstance.getResourceId()),
                eq(serviceHoster.getCapabilityService().getServiceName()), vars.capture(), eq(Map.of()),
                correlation.capture());
        assertThat(action.getValue().playbook()).isEqualTo("update.yml");
        assertThat(correlation.getValue())
                .isEqualTo(new JobCorrelation("SERVICE_UPDATE", serviceInstance.getId().toString()));
        assertThat(vars.getValue()).containsOnlyKeys("resource_id", "service_id", "service_name",
                "supported_connection_types", "docker_compose_file");
        assertThat(vars.getValue()).containsEntry("resource_id", serviceInstance.getResourceId().toString())
                .containsEntry("service_id", serviceInstance.getId().toString())
                .containsEntry("supported_connection_types", List.of("ssh", "winssh"));
        assertThat(vars.getValue().get("docker_compose_file")).isInstanceOf(DockerComposeFile.class);
        assertThat(updateJobRun.getUserUuid()).isEqualTo(USER_UUID);
        assertThat(updateJobRun.getAnsibleJobId()).isEqualTo(ansibleJobId);
        assertThat(serviceJobRegistry.find("SERVICE_UPDATE:" + serviceInstance.getId())).containsSame(updateJobRun);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rollbackWithTheSystemTokenIssuesOneSecretAndSendsItAsSecretVar() throws Exception {
        var issued = new ArrayList<ServiceInstanceClientCredentialsIssuer.ClientAccess>();
        // Keycloak is only reached through the issuer's own (service account) access, never with the caller's token
        var issuer = new ServiceInstanceClientCredentialsIssuer(
                () -> { throw new IllegalStateException("no Keycloak in this test"); }, () -> "https://keycloak/token") {
            @Override
            public String issueSecret(UUID serviceInstanceId, ClientAccess access) {
                issued.add(access);
                return "issued-secret-value";
            }
        };
        var handler = new ServiceUpdateHandler(serviceJobRegistry, resourceManagementClientFactory,
                serviceOrderJpaRepository, serviceInstancePersistence, serviceInstanceEventMessageSender, issuer,
                minioClient);
        targetVersion.setServiceOptionCategories(List.of(new ServiceOptionCategory(0L, "Access", List.of(
                deploymentVariableOption("AAS_SECRET", "AAS_CLIENT_SECRET"),
                deploymentVariableOption("SLM_SECRET", "SLM_CLIENT_SECRET")))));
        var latestOrder = serviceOrderJpaRepository.findByServiceInstanceId(serviceInstance.getId()).get(0);
        latestOrder.setServiceOptionValues(new ArrayList<>(List.of(
                new ServiceOptionValue("app|AAS_SECRET", "AAS_CLIENT_SECRET"),
                new ServiceOptionValue("app|SLM_SECRET", "SLM_CLIENT_SECRET"))));
        // system token of Service Management (automatic rollback): no user, no roles, no groups
        var systemToken = new JwtAuthenticationToken(Jwt.withTokenValue(USER_TOKEN).header("alg", "none")
                .subject("service-account-service_management").claim("azp", "service_management").build(), List.of());

        handler.updateServiceInstance(systemToken, serviceInstance, targetVersion,
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.ROLLBACK,
                "Automatic rollback: check FAILED", null, null);

        assertThat(issued).containsExactly(new ServiceInstanceClientCredentialsIssuer.ClientAccess(true, true));
        ArgumentCaptor<Map<String, String>> secretVars = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        verify(ansibleJobSubmitter).submit(eq(USER_TOKEN), any(), eq(serviceInstance.getResourceId()), anyString(),
                vars.capture(), secretVars.capture(), any());
        assertThat(secretVars.getValue()).containsEntry(ServiceInstanceClientCredentialsIssuer.SECRET_VAR,
                "issued-secret-value");
        // normal variables are stored with the job: only the placeholder
        var composeFile = (DockerComposeFile) vars.getValue().get("docker_compose_file");
        assertThat(composeFile.getServices().values()).singleElement().satisfies(service ->
                assertThat(service.getEnvironment()).containsEntry("SLM_SECRET", "__slm_secret__service_client_secret__")
                        .containsEntry("AAS_SECRET", "__slm_secret__service_client_secret__"));
        // the stored order keeps the variable names
        assertThat(latestOrder.getServiceOptionValues()).extracting(ServiceOptionValue::getValue)
                .containsExactly("AAS_CLIENT_SECRET", "SLM_CLIENT_SECRET");
    }

    private static ServiceOption option(String key, ServiceOptionValueType type, boolean editable) {
        return new ServiceOption("app", key, key, "", ServiceOptionType.ENVIRONMENT_VARIABLE, null, type, false, editable);
    }

    private ServiceOrder orderOnTargetVersion(int created, String limit) {
        var order = new ServiceOrder();
        order.setServiceInstanceId(serviceInstance.getId());
        order.setDeploymentCapabilityServiceId(capabilityServiceId);
        order.setServiceOfferingVersionId(targetVersion.getId());
        order.setServiceOrderResult(ServiceOrderResult.SUCCESSFULL);
        order.setCreated(new java.util.Date(created));
        order.setServiceOptionValues(List.of(new ServiceOptionValue("app|LIMIT", limit),
                new ServiceOptionValue("app|MODE", "auto")));
        return order;
    }

    @Test
    @SuppressWarnings("unchecked")
    void givenOptionValuesReplaceThoseOfTheLastOrderInTheJobAndTheNewOrder() throws Exception {
        targetVersion.setServiceOptionCategories(List.of(new ServiceOptionCategory(0L, "App", List.of(
                option("LIMIT", ServiceOptionValueType.INTEGER, true), option("MODE", ServiceOptionValueType.STRING, true)))));
        var latestOrder = orderOnTargetVersion(1, "5");
        when(serviceOrderJpaRepository.findByServiceInstanceId(serviceInstance.getId())).thenReturn(List.of(latestOrder));

        var run = serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion,
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.UPDATE,
                null, null, null, List.of(new ServiceOptionValue("app|LIMIT", "7")));

        assertThat(run.getServiceOrder().getServiceOptionValues()).containsExactly(
                new ServiceOptionValue("app|LIMIT", "7"), new ServiceOptionValue("app|MODE", "auto"));
        assertThat(latestOrder.getServiceOptionValues()).contains(new ServiceOptionValue("app|LIMIT", "5"));
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        verify(ansibleJobSubmitter).submit(anyString(), any(), any(), anyString(), vars.capture(), anyMap(), any());
        var composeFile = (DockerComposeFile) vars.getValue().get("docker_compose_file");
        assertThat(composeFile.getServices().values().iterator().next().getEnvironment().toString())
                .contains("LIMIT").contains("7").doesNotContain("5");
    }

    @Test
    void valuesOfOptionsTheTargetVersionNoLongerHasAreDropped() throws Exception {
        targetVersion.setServiceOptionCategories(List.of(new ServiceOptionCategory(0L, "App", List.of(
                option("LIMIT", ServiceOptionValueType.INTEGER, true)))));
        var latestOrder = orderOnTargetVersion(1, "5");
        latestOrder.setServiceOfferingVersionId(UUID.randomUUID());
        when(serviceOrderJpaRepository.findByServiceInstanceId(serviceInstance.getId())).thenReturn(List.of(latestOrder));

        var run = serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion,
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.UPDATE,
                null, null, null, List.of());

        assertThat(run.getServiceOrder().getServiceOptionValues())
                .containsExactly(new ServiceOptionValue("app|LIMIT", "5"));
    }

    @Test
    void maskedPasswordKeepsTheCurrentValueOrGetsTheDefaultOfTheVersion() {
        targetVersion.setServiceOptionCategories(List.of(new ServiceOptionCategory(1L, "Common", List.of(
                new ServiceOption("", "PW", "PW", "", ServiceOptionType.ENVIRONMENT_VARIABLE, "default",
                        ServiceOptionValueType.PASSWORD, false, true)))));
        var masked = List.of(new ServiceOptionValue("PW", "******"));

        assertThat(ServiceUpdateHandler.withoutMasks(targetVersion, List.of(new ServiceOptionValue("PW", "mine")), masked)).isEmpty();
        assertThat(ServiceUpdateHandler.withoutMasks(targetVersion, List.of(), masked))
                .containsExactly(new ServiceOptionValue("PW", "default"));
        var changed = List.of(new ServiceOptionValue("PW", "new"));
        assertThat(ServiceUpdateHandler.withoutMasks(targetVersion, List.of(), changed)).isEqualTo(changed);
    }

    @Test
    void fixedUnknownAndRepeatedOptionsAreRejectedBeforeAnyJob() {
        targetVersion.setServiceOptionCategories(List.of(new ServiceOptionCategory(0L, "App", List.of(
                option("LIMIT", ServiceOptionValueType.INTEGER, true), option("FIXED", ServiceOptionValueType.STRING, false),
                option("SYSTEM", ServiceOptionValueType.SYSTEM_VARIABLE, true),
                option("SECRET", ServiceOptionValueType.DEPLOYMENT_VARIABLE, true)))));
        for (var ids : List.of(List.of("app|FIXED"), List.of("app|SYSTEM"), List.of("app|SECRET"), List.of("app|OTHER"),
                List.of("app|LIMIT", "app|LIMIT"))) {
            assertThatThrownBy(() -> serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion,
                    org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.UPDATE,
                    null, null, null, ids.stream().map(id -> new ServiceOptionValue(id, "1")).toList()))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        org.mockito.Mockito.verifyNoInteractions(ansibleJobSubmitter);
    }

    @Test
    void rollbackTakesTheOptionValuesOfTheLastRunThatDidNotFailItsCheck() throws Exception {
        targetVersion.setServiceOptionCategories(List.of(new ServiceOptionCategory(0L, "App", List.of(
                option("LIMIT", ServiceOptionValueType.INTEGER, true), option("MODE", ServiceOptionValueType.STRING, true)))));
        var good = orderOnTargetVersion(1, "5");
        var failed = orderOnTargetVersion(2, "9");
        failed.setVerificationState(
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState.FAILED);
        when(serviceOrderJpaRepository.findByServiceInstanceId(serviceInstance.getId())).thenReturn(List.of(good, failed));

        var run = serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion,
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.ROLLBACK,
                null, null, null);

        assertThat(run.getServiceOrder().getServiceOptionValues()).contains(new ServiceOptionValue("app|LIMIT", "5"));
    }

    private static ServiceOption deploymentVariableOption(String key, String variable) {
        return new ServiceOption("app", key, key, "", ServiceOptionType.ENVIRONMENT_VARIABLE, variable,
                ServiceOptionValueType.DEPLOYMENT_VARIABLE, false, false);
    }

    @Test
    void secondUpdateOfSameInstanceIsRejectedWith409() throws Exception {
        serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion);

        assertThatThrownBy(() -> serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void successfulJobUpdatesVersionOfDbRepresentation() throws Exception {
        var updateJobRun = serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion);
        when(serviceInstancePersistence.getByIdUnfiltered(serviceInstance.getId())).thenReturn(Optional.of(serviceInstance));
        when(serviceInstancePersistence.getOwnerGroups(serviceInstance.getId())).thenReturn(Set.of("/owner-group"));

        serviceUpdateHandler.onUpdateJobFinished(updateJobRun, event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UPDATE, serviceInstance.getId()));

        assertThat(serviceInstance.getServiceOfferingVersionId()).isEqualTo(targetVersion.getId());
        verify(serviceInstancePersistence).update(serviceInstance);
        verify(serviceInstanceEventMessageSender).sendMessage(serviceInstance, ServiceInstanceEventType.UPDATED,
                Set.of("/owner-group"));
        assertThat(updateJobRun.getServiceOrder().getServiceOrderResult()).isEqualTo(ServiceOrderResult.SUCCESSFULL);
        verify(serviceOrderJpaRepository).save(updateJobRun.getServiceOrder());
        verify(clientCredentialsIssuer).removeUnusedAccess(targetVersion,
                updateJobRun.getServiceOrder().getServiceOptionValues(), serviceInstance.getId());
    }

    @Test
    void failedJobFailsTheOrder() throws Exception {
        var updateJobRun = serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion);

        serviceUpdateHandler.onUpdateJobFinished(updateJobRun, event(ansibleJobId, AnsibleJobStatus.TIMED_OUT,
                ServiceJobRun.CORRELATION_TYPE_UPDATE, serviceInstance.getId()));

        assertThat(updateJobRun.getServiceOrder().getServiceOrderResult()).isEqualTo(ServiceOrderResult.FAILED);
        verify(serviceOrderJpaRepository).save(updateJobRun.getServiceOrder());
        verify(serviceInstancePersistence, never()).update(any());
        // the running version still needs its access
        verify(clientCredentialsIssuer, never()).removeUnusedAccess(any(), any(), any());
    }

    @Test
    void newJobAbortsPendingVerificationOfTheInstance() throws Exception {
        serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion);

        verify(serviceOrderJpaRepository).abortPendingVerification(serviceInstance.getId());
    }

    @Test
    void pendingVerificationIsAbortedBeforeTheJobStarts() throws Exception {
        serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion);

        var inOrder = org.mockito.Mockito.inOrder(serviceOrderJpaRepository, ansibleJobSubmitter);
        inOrder.verify(serviceOrderJpaRepository).abortPendingVerification(serviceInstance.getId());
        inOrder.verify(ansibleJobSubmitter).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
    }

    @Test
    void failedRollbackJobNotifiesTheOwnersAndSaysSo() throws Exception {
        var updateJobRun = serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion,
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.ROLLBACK,
                "Automatic rollback: check FAILED", null, null);
        when(serviceInstancePersistence.getByIdUnfiltered(serviceInstance.getId())).thenReturn(Optional.of(serviceInstance));

        serviceUpdateHandler.onUpdateJobFinished(updateJobRun, event(ansibleJobId, AnsibleJobStatus.FAILED,
                ServiceJobRun.CORRELATION_TYPE_UPDATE, serviceInstance.getId()));

        assertThat(updateJobRun.getServiceOrder().getReason()).startsWith("Rollback job FAILED: the instance was not rolled back");
        verify(serviceInstanceEventMessageSender).sendMessage(eq(serviceInstance),
                eq(org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceInstanceEventType.CHECK_NEEDS_ATTENTION),
                any());
    }

    @Test
    void updateAndRollbackRecordVersionTypeAndJobInOrder() throws Exception {
        var changeRequestId = java.util.UUID.randomUUID();
        var updateJobRun = serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion,
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.ROLLBACK,
                "post-deployment check failed", "approver-sub", changeRequestId);
        verify(ansibleJobSubmitter).submitToTargets(anyString(), any(), org.mockito.ArgumentMatchers.anyList(), any(),
                anyMap(), anyMap(), any(), any(), eq("approver-sub"));
        when(serviceInstancePersistence.getByIdUnfiltered(serviceInstance.getId())).thenReturn(Optional.of(serviceInstance));

        serviceUpdateHandler.onUpdateJobFinished(updateJobRun, event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UPDATE, serviceInstance.getId()));

        var order = updateJobRun.getServiceOrder();
        assertThat(order.getServiceOfferingVersionId()).isEqualTo(targetVersion.getId());
        assertThat(order.getType()).isEqualTo(
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.ROLLBACK);
        assertThat(order.getTriggeredBy()).isEqualTo(USER_UUID);
        assertThat(order.getReason()).isEqualTo("post-deployment check failed");
        assertThat(order.getAnsibleJobId()).isEqualTo(ansibleJobId);
        assertThat(order.getOnBehalfOf()).isEqualTo("approver-sub");
        assertThat(order.getChangeRequestId()).isEqualTo(changeRequestId);
    }

    @Test
    void successfulUpdateToVersionWithRuleStartsVerificationButRollbackDoesNot() throws Exception {
        targetVersion.setPostDeploymentCheck(
                new org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.PostDeploymentCheckRule(Map.of(), 5, 30));
        var updateJobRun = serviceUpdateHandler.updateServiceInstance(jwt(), serviceInstance, targetVersion);
        when(serviceInstancePersistence.getByIdUnfiltered(serviceInstance.getId())).thenReturn(Optional.of(serviceInstance));
        serviceUpdateHandler.onUpdateJobFinished(updateJobRun, event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UPDATE, serviceInstance.getId()));
        var order = updateJobRun.getServiceOrder();
        assertThat(order.getVerificationState()).isEqualTo(
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState.PENDING);
        assertThat(order.getVerificationDeadline()).isNotNull();

        var rollbackRun = new org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun(
                USER_UUID, serviceInstance.getId(), new ServiceOrder(), serviceInstance.getResourceId(), targetVersion);
        rollbackRun.getServiceOrder().setType(
                org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.ROLLBACK);
        serviceUpdateHandler.onUpdateJobFinished(rollbackRun, event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UPDATE, serviceInstance.getId()));
        assertThat(rollbackRun.getServiceOrder().getVerificationState()).isNull();
        verify(serviceInstanceEventMessageSender).sendMessage(eq(serviceInstance), eq(ServiceInstanceEventType.ROLLED_BACK), any());
    }
}
