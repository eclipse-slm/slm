package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeMismatchException;
import org.eclipse.slm.resource_management.common.target_runtime.ImageSelection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.springframework.web.server.ResponseStatusException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.springframework.http.HttpStatus;
import org.eclipse.slm.vault.client.exceptions.VaultGroupNotFoundException;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.vault.client.exceptions.VaultKvSecretsNotFoundException;
import org.eclipse.slm.vault.model.kv.KvSecrets;
import org.eclipse.slm.vault.model.kv.KvSecretsMetadata;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.cluster_capabilities.model.ClusterCreateRequest;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterMemberType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameter;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterRequiredType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionConfigParameterValueType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClusterCreateFunctionsTest {

    private ClusterFunctionsFixture fixture;
    private ClusterCreateFunctions functions;
    private DeploymentCapability capability;
    private ClusterCapabilityService service;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ClusterFunctionsFixture();
        functions = fixture.createFunctions();
        capability = ClusterTestData.capability();
        service = ClusterTestData.clusterService(capability);
        when(fixture.resourcesKv.getSecretsOfPathOrThrow(anyString()))
                .thenThrow(new VaultKvSecretsNotFoundException("resources"));
        when(fixture.resourcesKv.getSecretsOfPath(anyString())).thenReturn(Optional.empty());
    }

    private ClusterJob job(ClusterCreateRequest request) {
        var job = new ClusterJob(ClusterJob.CORRELATION_TYPE_CREATE, service, ClusterTestData.USER_UUID);
        job.setClusterCreateRequest(request);
        return job;
    }

    private static KvSecrets secrets(Map<String, String> data) {
        return new KvSecrets(new HashMap<>(data), mock(KvSecretsMetadata.class));
    }

    @Test
    void createSubmitsInstallActionWithoutResourceAndServiceName() {
        var clusterJob = functions.create(service, ClusterTestData.jwt(), ClusterTestData.createRequest(capability, false));

        var submitted = fixture.captureSubmit();
        assertThat(submitted.token()).isEqualTo(ClusterTestData.USER_TOKEN);
        assertThat(submitted.action().playbook()).isEqualTo("install.yml");
        assertThat(submitted.action().timeoutMinutes()).isEqualTo(ClusterTestData.JOB_TIMEOUT_MINUTES);
        assertThat(submitted.targets()).isEmpty();
        assertThat(submitted.secretOutputPath()).isEqualTo("resources/" + service.getServiceId().toString());
        assertThat(submitted.serviceName()).isNull();
        assertThat(submitted.vars()).containsOnly(
                Map.entry("resource_id", service.getServiceId().toString()),
                Map.entry("service_name", service.getServiceName()),
                Map.entry("supported_connection_types", List.of("ssh", "winssh")));
        assertThat(submitted.secretVars()).isEmpty();
        assertThat(submitted.correlation().type()).isEqualTo("CLUSTER_CREATE");
        assertThat(submitted.correlation().id()).isEqualTo(service.getServiceId().toString());
        assertThat(clusterJob.getUserUuid()).isEqualTo(ClusterTestData.USER_UUID);
        assertThat(clusterJob.getAnsibleJobId()).isEqualTo(fixture.ansibleJobId);
        assertThat(fixture.registry.find("CLUSTER_CREATE:" + service.getServiceId())).containsSame(clusterJob);
        // DB entry stays INSTALL until the job event arrives
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.INSTALL);
        verify(fixture.clusterCapabilityServicePersistence).save(service, "/owner-group");
        verify(fixture.notificationMessageSender, never()).sendMessage(any());
    }

    @Test
    void createWithSkipInstallSubmitsNothingAndCompletesImmediately() {
        functions.create(service, ClusterTestData.jwt(), ClusterTestData.createRequest(capability, true));

        verifyNoInteractions(fixture.submitter);
        assertThat(fixture.registry.find("CLUSTER_CREATE:" + service.getServiceId())).isEmpty();
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
        verify(fixture.notificationMessageSender).sendMessage(any(NotificationEventMessage.class));
    }

    @Test
    void createGivesTheOwnerGroupWriteAccessToTheClusterSecretsBeforeSaving() {
        functions.create(service, ClusterTestData.jwt(), ClusterTestData.createRequest(capability, false));

        var id = service.getServiceId();
        var acl = fixture.vaultAdminClient.acl();
        var order = inOrder(acl, fixture.clusterCapabilityServicePersistence, fixture.submitter);
        order.verify(acl).createOrUpdatePolicy("policy_resource_" + id,
                "path \"resources/data/" + id + "*\" { capabilities = [\"create\", \"update\", \"read\", \"list\"] }");
        order.verify(acl).addPolicyToGroup("/owner-group", "policy_resource_" + id);
        order.verify(fixture.clusterCapabilityServicePersistence).save(service, "/owner-group");
        order.verify(fixture.submitter).submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any());
        // no Vault group, group alias or Keycloak role of its own any more
        verify(acl, never()).createOrUpdateGroup(anyString(), any(), anyList());
        verify(fixture.vaultAdminClient.auth(), never()).addJwtGroupAlias(anyString(), anyString(), anyString());
    }

    @Test
    void createIsRepeatable() {
        functions.create(service, ClusterTestData.jwt(), ClusterTestData.createRequest(capability, true));
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
        functions.create(service, ClusterTestData.jwt(), ClusterTestData.createRequest(capability, true));

        verify(fixture.vaultAdminClient.acl(), times(2)).addPolicyToGroup("/owner-group",
                "policy_resource_" + service.getServiceId());
    }

    @Test
    void createForOwnerGroupWithoutVaultGroupFailsBeforeAnythingIsStored() {
        var acl = fixture.vaultAdminClient.acl();
        doThrow(new VaultGroupNotFoundException("/owner-group")).when(acl).addPolicyToGroup(anyString(), anyString());

        assertThatThrownBy(() -> functions.create(service, ClusterTestData.jwt(),
                ClusterTestData.createRequest(capability, false)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
        verify(acl).deletePolicy("policy_resource_" + service.getServiceId());
        verify(fixture.clusterCapabilityServicePersistence, never()).save(any(), anyString());
        verifyNoInteractions(fixture.submitter);
    }

    @Test
    void createWithoutImageForAllMembersSetsTheClusterToFailed() {
        var targetRuntimeService = mock(TargetRuntimeService.class);
        when(targetRuntimeService.selectOrProbe(any(), any(), any(), any()))
                .thenReturn(new ImageSelection(ImageSelection.Status.INCOMPATIBLE, null, "no image fits"));
        fixture.registry.setTargetRuntimeService(targetRuntimeService);

        assertThatThrownBy(() -> functions.create(service, ClusterTestData.jwt(),
                ClusterTestData.createRequest(capability, false)))
                .isInstanceOf(TargetRuntimeMismatchException.class);
        // stored, but FAILED: it can be force deleted
        verifyNoInteractions(fixture.submitter);
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.FAILED);
        verify(fixture.clusterCapabilityServicePersistence).update(service);
    }

    @Test
    void createRejectedByAnsibleServiceSetsTheClusterToFailed() throws Exception {
        when(fixture.submitter.submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any()))
                .thenThrow(new AnsibleJobRejectedException(403, AnsibleJobErrorCode.SECRET_ACCESS_DENIED));

        assertThatThrownBy(() -> functions.create(service, ClusterTestData.jwt(),
                ClusterTestData.createRequest(capability, false)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        // stored, but FAILED: it can be force deleted
        verify(fixture.clusterCapabilityServicePersistence).save(service, "/owner-group");
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.FAILED);
        verify(fixture.clusterCapabilityServicePersistence).update(service);
        assertThat(fixture.registry.find("CLUSTER_CREATE:" + service.getServiceId())).isEmpty();
    }

    @Test
    void completeInstallSetsReadyAndNotifiesUser() {
        functions.completeInstall(job(ClusterTestData.createRequest(capability, false)));

        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
        verify(fixture.clusterCapabilityServicePersistence).update(service);
        var notification = ArgumentCaptor.forClass(NotificationEventMessage.class);
        verify(fixture.notificationMessageSender).sendMessage(notification.capture());
        assertThat(notification.getValue().getUserId()).isEqualTo(ClusterTestData.USER_UUID);
        assertThat(notification.getValue().getNotificationEventType()).isEqualTo(NotificationEventType.CREATED);
        assertThat(notification.getValue().getPayload()).isEqualTo(ClusterNotifications.payload(service));
        verify(fixture.resourcesKv, never()).addSecretsToKvEngine(anyString(), anyMap());
    }

    @Test
    void completeInstallCopiesTheSecretOutputToTheKubeConfParameterName() throws Exception {
        var inVault = Map.of("kube_conf", ClusterTestData.KUBE_CONF, "other", "kept");
        when(fixture.resourcesKv.getSecretsOfPath(service.getServiceId().toString())).thenReturn(Optional.of(secrets(inVault)));
        doReturn(secrets(Map.of(ClusterTestData.KUBE_CONF_PARAMETER, ClusterTestData.KUBE_CONF)))
                .when(fixture.resourcesKv).getSecretsOfPathOrThrow(service.getServiceId().toString());

        functions.completeInstall(job(ClusterTestData.createRequest(capability, false)));

        var order = inOrder(fixture.resourcesKv, fixture.clusterCapabilityServicePersistence);
        order.verify(fixture.resourcesKv).addSecretsToKvEngine(service.getServiceId().toString(),
                Map.of("other", "kept", ClusterTestData.KUBE_CONF_PARAMETER, ClusterTestData.KUBE_CONF));
        order.verify(fixture.clusterCapabilityServicePersistence).update(service);
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
    }

    @Test
    void completeInstallKeepsTheSecretOutputIfItAlreadyHasTheParameterName() throws Exception {
        var parameter = new ActionConfigParameter("kube_conf", "Kube config", "", ActionConfigParameterValueType.KUBE_CONF,
                "", ActionConfigParameterRequiredType.SKIP, true);
        capability.getActions().get(ActionType.INSTALL).setConfigParameters(List.of(parameter));
        when(fixture.resourcesKv.getSecretsOfPath(service.getServiceId().toString()))
                .thenReturn(Optional.of(secrets(Map.of("kube_conf", ClusterTestData.KUBE_CONF))));

        functions.completeInstall(job(ClusterTestData.createRequest(capability, false)));

        verify(fixture.resourcesKv, never()).addSecretsToKvEngine(anyString(), anyMap());
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
    }

    @Test
    void completeInstallOfManagedClusterMergesRequestParametersIntoTheExistingSecret() throws Exception {
        var parameter = new ActionConfigParameter("api_token", "Token", "", ActionConfigParameterValueType.STRING,
                "", ActionConfigParameterRequiredType.ALWAYS, true);
        capability.getActions().get(ActionType.INSTALL).setConfigParameters(List.of(parameter));
        service.setManaged(true);
        when(fixture.resourcesKv.getSecretsOfPath(service.getServiceId().toString()))
                .thenReturn(Optional.of(secrets(Map.of("kube_conf", ClusterTestData.KUBE_CONF, "api_token", "old"))));
        doReturn(secrets(Map.of("kube_conf", ClusterTestData.KUBE_CONF, "api_token", "new")))
                .when(fixture.resourcesKv).getSecretsOfPathOrThrow(service.getServiceId().toString());
        var request = ClusterTestData.createRequest(capability, false);
        request.setConfigParameterValues(new HashMap<>(Map.of("api_token", "new")));

        functions.completeInstall(job(request));

        verify(fixture.resourcesKv).addSecretsToKvEngine(service.getServiceId().toString(),
                Map.of("kube_conf", ClusterTestData.KUBE_CONF, "api_token", "new"));
    }

    @Test
    void completeInstallWithoutKubeConfSecretStillCompletes() {
        functions.completeInstall(job(ClusterTestData.createRequest(capability, false)));

        verify(fixture.resourcesKv, never()).addSecretsToKvEngine(anyString(), anyMap());
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
    }

    @Test
    void createTargetsTheMembersAndSubmitsTheSecretOutputPath() {
        var master = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var worker1 = UUID.fromString("00000000-0000-0000-0000-000000000002");
        var worker2 = UUID.fromString("00000000-0000-0000-0000-000000000003");
        capability.setClusterMemberTypes(List.of(new ClusterMemberType("master", "Master", 1, false),
                new ClusterMemberType("worker", "Worker", 0, true)));
        service.getMemberMapping().put(worker2, "worker");
        service.getMemberMapping().put(master, "master");
        service.getMemberMapping().put(worker1, "worker");

        functions.create(service, ClusterTestData.jwt(), ClusterTestData.createRequest(capability, false));

        var submitted = fixture.captureSubmit();
        // ordered by member type (capability order), then by id; every member is in the group of its member type
        assertThat(submitted.targets()).containsExactly(AnsibleJobTargetDTO.of(master, "master"),
                AnsibleJobTargetDTO.of(worker1, "worker"), AnsibleJobTargetDTO.of(worker2, "worker"));
        assertThat(submitted.secretOutputPath()).isEqualTo("resources/" + service.getServiceId().toString());
    }
}
