package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import static org.mockito.Mockito.clearInvocations;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterMemberType;
import org.eclipse.slm.resource_management.features.cluster_capabilities.ScaleUpOperation;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobCancelResult;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.HashMap;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClusterDeleteFunctionsTest {

    private ClusterFunctionsFixture fixture;
    private ClusterCapabilityService service;
    private UUID clusterUuid;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ClusterFunctionsFixture();
        service = ClusterTestData.clusterService(ClusterTestData.capability());
        service.setStatus(CapabilityServiceStatus.READY);
        clusterUuid = service.getServiceId();
        when(fixture.clusterCapabilityServicePersistence.getById(clusterUuid)).thenReturn(Optional.of(service));
    }

    @Test
    void deleteSubmitsUninstallActionAndSetsStatusUninstall() throws Exception {
        fixture.deleteFunctions().delete(ClusterTestData.jwt(), clusterUuid);

        var submitted = fixture.captureSubmit();
        assertThat(submitted.token()).isEqualTo(ClusterTestData.USER_TOKEN);
        assertThat(submitted.action().playbook()).isEqualTo("uninstall.yml");
        assertThat(submitted.action().timeoutMinutes()).isEqualTo(ClusterTestData.JOB_TIMEOUT_MINUTES);
        assertThat(submitted.targets()).isEmpty();
        assertThat(submitted.secretOutputPath()).isNull();
        assertThat(submitted.serviceName()).isNull();
        assertThat(submitted.vars()).containsOnly(
                Map.entry("resource_id", service.getServiceId().toString()),
                Map.entry("service_name", service.getServiceName()),
                Map.entry("supported_connection_types", List.of("ssh")));
        assertThat(submitted.correlation().type()).isEqualTo("CLUSTER_DELETE");
        assertThat(submitted.correlation().id()).isEqualTo(service.getServiceId().toString());
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.UNINSTALL);
        verify(fixture.clusterCapabilityServicePersistence).update(service);
        var clusterJob = fixture.registry.find("CLUSTER_DELETE:" + service.getServiceId()).orElseThrow();
        assertThat(clusterJob.getAnsibleJobId()).isEqualTo(fixture.ansibleJobId);
        assertThat(clusterJob.getUserUuid()).isEqualTo(ClusterTestData.USER_UUID);
    }

    private final UUID member = UUID.randomUUID();

    /** Registers a running operation as if it had been started before, then forgets that submission. */
    private ClusterJob running(String correlationType) {
        service.getMemberMapping().put(member, "worker");
        var action = (AnsibleAction) service.getCapability().getActions().get(ActionType.INSTALL);
        var clusterJob = new ClusterJob(correlationType, service, ClusterTestData.USER_UUID);
        fixture.registry.submit(clusterJob, ClusterTestData.USER_TOKEN, action, List.of(), new HashMap<>(), null);
        clearInvocations(fixture.submitter);
        return clusterJob;
    }

    @Test
    void deleteDuringScaleUpCancelsItAndUninstallsIncludingTheNewMember() {
        var scaleUp = running("CLUSTER_SCALE");
        var added = UUID.randomUUID();
        scaleUp.setScaleOperation(new ScaleUpOperation(added, new ClusterMemberType("worker", "Worker", 0, true)));
        when(fixture.submitter.cancel(ClusterTestData.USER_TOKEN, fixture.ansibleJobId))
                .thenReturn(AnsibleJobCancelResult.CANCEL_REQUESTED);
        when(fixture.submitter.getJob(ClusterTestData.USER_TOKEN, fixture.ansibleJobId))
                .thenReturn(Optional.of(ClusterTestData.job(fixture.ansibleJobId, AnsibleJobStatus.RUNNING)))
                .thenReturn(Optional.of(ClusterTestData.job(fixture.ansibleJobId, AnsibleJobStatus.CANCELED)));

        fixture.deleteFunctions().delete(ClusterTestData.jwt(), clusterUuid);

        assertThat(fixture.registry.find("CLUSTER_SCALE:" + clusterUuid)).isEmpty();
        var submitted = fixture.captureSubmit();
        assertThat(submitted.correlation().type()).isEqualTo("CLUSTER_DELETE");
        assertThat(submitted.targets()).extracting(AnsibleJobTargetDTO::resourceId).containsExactly(member, added);
        assertThat(scaleUp.getCanceledByDelete()).isTrue();
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.UNINSTALL);
        assertThat(fixture.registry.find("CLUSTER_DELETE:" + clusterUuid)).isPresent();
    }

    @Test
    void deleteDuringCreateCancelsItAndUninstallsTheMembers() {
        running("CLUSTER_CREATE");
        when(fixture.submitter.cancel(ClusterTestData.USER_TOKEN, fixture.ansibleJobId))
                .thenReturn(AnsibleJobCancelResult.NOT_CANCELABLE);
        when(fixture.submitter.getJob(ClusterTestData.USER_TOKEN, fixture.ansibleJobId))
                .thenReturn(Optional.of(ClusterTestData.job(fixture.ansibleJobId, AnsibleJobStatus.FAILED)));

        fixture.deleteFunctions().delete(ClusterTestData.jwt(), clusterUuid);

        assertThat(fixture.registry.find("CLUSTER_CREATE:" + clusterUuid)).isEmpty();
        var submitted = fixture.captureSubmit();
        assertThat(submitted.correlation().type()).isEqualTo("CLUSTER_DELETE");
        assertThat(submitted.targets()).extracting(AnsibleJobTargetDTO::resourceId).containsExactly(member);
    }

    @Test
    void deleteIsRejectedIfTheRunningJobIsNotTheUsers() {
        var scale = running("CLUSTER_SCALE");
        when(fixture.submitter.cancel(ClusterTestData.USER_TOKEN, fixture.ansibleJobId))
                .thenReturn(AnsibleJobCancelResult.NOT_FOUND);

        assertConflictAndNothingChanged("CLUSTER_SCALE");
        verify(fixture.submitter, never()).getJob(any(), any());
        // not canceled: its end is still reported
        assertThat(scale.getCanceledByDelete()).isFalse();
    }

    @Test
    void deleteIsRejectedIfTheCanceledJobDoesNotEndInTime() {
        running("CLUSTER_CREATE");
        when(fixture.submitter.cancel(ClusterTestData.USER_TOKEN, fixture.ansibleJobId))
                .thenReturn(AnsibleJobCancelResult.CANCEL_REQUESTED);
        when(fixture.submitter.getJob(ClusterTestData.USER_TOKEN, fixture.ansibleJobId))
                .thenReturn(Optional.of(ClusterTestData.job(fixture.ansibleJobId, AnsibleJobStatus.RUNNING)));

        assertConflictAndNothingChanged("CLUSTER_CREATE");
    }

    @Test
    void deleteIsRejectedWhileTheRunningJobIsStillBeingSubmitted() {
        running("CLUSTER_SCALE").setAnsibleJobId(null);

        assertConflictAndNothingChanged("CLUSTER_SCALE");
        verify(fixture.submitter, never()).cancel(any(), any());
    }

    private void assertConflictAndNothingChanged(String runningOperation) {
        assertThatThrownBy(() -> fixture.deleteFunctions().delete(ClusterTestData.jwt(), clusterUuid))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(fixture.registry.find(runningOperation + ":" + clusterUuid)).isPresent();
        assertThat(fixture.registry.find("CLUSTER_DELETE:" + clusterUuid)).isEmpty();
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
        verify(fixture.submitter, never()).submitToTargets(any(), any(), any(), any(), any(), any(), any(), any());
        verify(fixture.clusterCapabilityServicePersistence, never()).update(any());
    }

    @Test
    void forceDeleteRemovesAFailedClusterWithoutUninstallJob() {
        service.setStatus(CapabilityServiceStatus.FAILED);

        fixture.deleteFunctions().forceDelete(ClusterTestData.jwt(), clusterUuid);

        verifyNoInteractions(fixture.submitter);
        verify(fixture.resourcesKv).deleteSecretFromKvEngine(clusterUuid.toString());
        verify(fixture.vaultAdminClient.acl()).deletePolicy(ClusterCreateFunctions.secretsPolicyName(clusterUuid));
        verify(fixture.clusterCapabilityServicePersistence).delete(clusterUuid);
        verify(fixture.notificationMessageSender).sendMessage(any());
    }

    @Test
    void forceDeleteOfAClusterThatIsNotFailedIsRejected() {
        // READY (setUp)
        assertThatThrownBy(() -> fixture.deleteFunctions().forceDelete(ClusterTestData.jwt(), clusterUuid))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(fixture.clusterCapabilityServicePersistence, never()).delete(any());
        verifyNoInteractions(fixture.submitter);
    }

    @Test
    void forceDeleteWhileAnOperationRunsIsRejected() {
        service.setStatus(CapabilityServiceStatus.FAILED);
        var action = (AnsibleAction) service.getCapability().getActions().get(ActionType.UNINSTALL);
        fixture.registry.submit(new ClusterJob("CLUSTER_DELETE", service, ClusterTestData.USER_UUID),
                ClusterTestData.USER_TOKEN, action, List.of(), new HashMap<>(), null);

        assertThatThrownBy(() -> fixture.deleteFunctions().forceDelete(ClusterTestData.jwt(), clusterUuid))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(fixture.clusterCapabilityServicePersistence, never()).delete(any());
    }

    @Test
    void deleteOfUnknownClusterStartsNoJob() throws Exception {
        fixture.deleteFunctions().delete(ClusterTestData.jwt(), UUID.randomUUID());

        verifyNoInteractions(fixture.submitter);
        verify(fixture.clusterCapabilityServicePersistence, never()).update(any());
    }

    @Test
    void completeDeleteRemovesVaultAndDbDataInOrder() throws Exception {
        var clusterJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_DELETE, service, ClusterTestData.USER_UUID);

        fixture.deleteFunctions().completeDelete(clusterJob);

        var id = service.getServiceId().toString();
        var acl = fixture.vaultAdminClient.acl();
        var order = inOrder(fixture.resourcesKv, acl, fixture.clusterCapabilityServicePersistence, fixture.notificationMessageSender);
        order.verify(fixture.resourcesKv).deleteSecretFromKvEngine(id);
        order.verify(acl).deletePolicy("policy_resource_" + id);
        verify(acl, never()).deleteGroupByName(anyString());
        order.verify(fixture.clusterCapabilityServicePersistence).delete(service.getServiceId());
        var notification = ArgumentCaptor.forClass(NotificationEventMessage.class);
        order.verify(fixture.notificationMessageSender).sendMessage(notification.capture());
        assertThat(notification.getValue().getUserId()).isEqualTo(ClusterTestData.USER_UUID);
        assertThat(notification.getValue().getNotificationEventType()).isEqualTo(NotificationEventType.DELETED);
        assertThat(notification.getValue().getPayload()).isEqualTo(ClusterNotifications.payload(service));
        // no job runner policy is granted access to cluster secrets any more: nothing to remove (and getPolicy of a
        // non-existing policy would throw before the cleanup)
        verify(acl, never()).removeRuleFromPolicy(anyString(), anyString());
        verify(acl, never()).getPolicy(anyString());
    }
}
