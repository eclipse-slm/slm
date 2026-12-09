package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import static org.mockito.Mockito.never;
import java.util.Optional;
import java.util.List;
import org.mockito.ArgumentCaptor;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.resource_management.features.capabilities.persistence.ClusterCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.cluster_capabilities.ScaleDownOperation;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventHandler;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClusterJobEventHandlerTest {

    private ClusterJobRegistry registry;
    private ClusterCreateFunctions createFunctions;
    private ClusterScaleFunctions scaleFunctions;
    private ClusterDeleteFunctions deleteFunctions;
    private ClusterJobEventHandler handler;
    private ClusterCapabilityServicePersistence persistence;
    private NotificationMessageSender notificationMessageSender;
    private ClusterCapabilityService service;
    private AnsibleAction action;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() {
        var submitter = mock(AnsibleJobSubmitter.class);
        ansibleJobId = UUID.randomUUID();
        when(submitter.submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any()))
                .thenReturn(ClusterTestData.job(ansibleJobId));
        registry = new ClusterJobRegistry(submitter, ClusterTestData.JOB_TIMEOUT_MINUTES,
                ClusterTestData.STALE_GRACE_MINUTES, java.time.Clock.systemUTC());
        createFunctions = mock(ClusterCreateFunctions.class);
        scaleFunctions = mock(ClusterScaleFunctions.class);
        deleteFunctions = mock(ClusterDeleteFunctions.class);
        persistence = mock(ClusterCapabilityServicePersistence.class);
        notificationMessageSender = mock(NotificationMessageSender.class);
        handler = new ClusterJobEventHandler(registry, createFunctions, scaleFunctions, deleteFunctions, persistence,
                notificationMessageSender);
        var capability = ClusterTestData.capability();
        service = ClusterTestData.clusterService(capability);
        when(persistence.getById(service.getServiceId())).thenReturn(Optional.of(service));
        action = (AnsibleAction) capability.getActions().get(ActionType.INSTALL);
    }

    private ClusterJob submit(String correlationType) {
        var job = new ClusterJob(correlationType, service, ClusterTestData.USER_UUID);
        registry.submit(job, ClusterTestData.USER_TOKEN, action, null, new HashMap<>(), null);
        return job;
    }

    @Test
    void isAnAnsibleJobEventHandlerForTheThreeClusterCorrelationTypes() {
        assertThat((AnsibleJobEventHandler) handler).isNotNull();
        assertThat(handler.correlationTypes()).containsExactlyInAnyOrder("CLUSTER_CREATE", "CLUSTER_SCALE", "CLUSTER_DELETE");
    }

    @Test
    void successfulCreateCompletesTheInstall() {
        var job = submit("CLUSTER_CREATE");

        handler.handle(ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", service, Map.of()));

        verify(createFunctions).completeInstall(same(job));
        assertThat(registry.find(job.getKey())).isEmpty();
    }

    @Test
    void successfulScaleCompletesTheScale() {
        var job = submit("CLUSTER_SCALE");
        job.setScaleOperation(new ScaleDownOperation(UUID.randomUUID()));

        handler.handle(ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_SCALE", service, null));

        verify(scaleFunctions).completeScale(same(job));
        verifyNoInteractions(createFunctions, deleteFunctions);
    }

    @Test
    void successfulDeleteCompletesTheDelete() {
        var job = submit("CLUSTER_DELETE");

        handler.handle(ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_DELETE", service, null));

        verify(deleteFunctions).completeDelete(same(job));
        verifyNoInteractions(createFunctions, scaleFunctions);
    }

    @ParameterizedTest
    @EnumSource(value = AnsibleJobStatus.class, names = {"FAILED", "CANCELED", "TIMED_OUT"})
    void failedCreateSetsTheClusterToFailedAndNotifiesTheUser(AnsibleJobStatus status) {
        var job = submit("CLUSTER_CREATE");

        handler.handle(ClusterTestData.event(ansibleJobId, status, "CLUSTER_CREATE", service, null));

        verifyNoInteractions(createFunctions, scaleFunctions, deleteFunctions);
        assertThat(registry.find(job.getKey())).isEmpty();
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.FAILED);
        verify(persistence).update(service);
        assertFailureNotified();
    }

    @Test
    void failedCreateOfAClusterBeingDeletedKeepsItsStatus() {
        service.setStatus(CapabilityServiceStatus.UNINSTALL);
        submit("CLUSTER_CREATE");

        handler.handle(ClusterTestData.event(ansibleJobId, AnsibleJobStatus.CANCELED, "CLUSTER_CREATE", service, null));

        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.UNINSTALL);
        verify(persistence, never()).update(any());
        assertFailureNotified();
    }

    @Test
    void scaleCanceledByADeleteIsNotReportedAsFailure() {
        service.setStatus(CapabilityServiceStatus.UNINSTALL);
        var job = submit("CLUSTER_SCALE");
        job.setScaleOperation(new ScaleDownOperation(UUID.randomUUID()));
        job.setCanceledByDelete(true);

        handler.handle(ClusterTestData.event(ansibleJobId, AnsibleJobStatus.CANCELED, "CLUSTER_SCALE", service, null));

        verifyNoInteractions(notificationMessageSender);
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.UNINSTALL);
    }

    @Test
    void failedDeleteSetsTheClusterToFailed() {
        service.setStatus(CapabilityServiceStatus.UNINSTALL);
        submit("CLUSTER_DELETE");

        handler.handle(ClusterTestData.event(ansibleJobId, AnsibleJobStatus.FAILED, "CLUSTER_DELETE", service, null));

        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.FAILED);
        verify(persistence).update(service);
        assertFailureNotified();
    }

    @Test
    void failedScaleKeepsTheClusterAndNotifiesTheUser() {
        service.setStatus(CapabilityServiceStatus.READY);
        var job = submit("CLUSTER_SCALE");
        job.setScaleOperation(new ScaleDownOperation(UUID.randomUUID()));

        handler.handle(ClusterTestData.event(ansibleJobId, AnsibleJobStatus.FAILED, "CLUSTER_SCALE", service, null));

        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
        verify(persistence, never()).update(any());
        verifyNoInteractions(scaleFunctions);
        assertFailureNotified();
    }

    @Test
    void createWithoutJobResultAfterItsTimeoutIsFailed() {
        var job = submit("CLUSTER_CREATE");
        job.setSubmittedAt(null); // entries without submission time count as stale right away

        handler.failStaleOperations();

        assertThat(registry.find(job.getKey())).isEmpty();
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.FAILED);
        assertFailureNotified();
    }

    @Test
    void clustersInInstallOrUninstallAtStartupAreSetToFailed() {
        var installing = ClusterTestData.clusterService(ClusterTestData.capability());
        installing.setStatus(CapabilityServiceStatus.INSTALL);
        var uninstalling = ClusterTestData.clusterService(ClusterTestData.capability());
        uninstalling.setStatus(CapabilityServiceStatus.UNINSTALL);
        var ready = ClusterTestData.clusterService(ClusterTestData.capability());
        ready.setStatus(CapabilityServiceStatus.READY);
        when(persistence.getAll()).thenReturn(List.of(installing, uninstalling, ready));

        handler.failOperationsInterruptedByRestart();

        assertThat(installing.getStatus()).isEqualTo(CapabilityServiceStatus.FAILED);
        assertThat(uninstalling.getStatus()).isEqualTo(CapabilityServiceStatus.FAILED);
        assertThat(ready.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
        verify(persistence).update(installing);
        verify(persistence).update(uninstalling);
        verify(persistence, never()).update(ready);
    }

    private void assertFailureNotified() {
        var notification = ArgumentCaptor.forClass(NotificationEventMessage.class);
        verify(notificationMessageSender).sendMessage(notification.capture());
        assertThat(notification.getValue().getUserId()).isEqualTo(ClusterTestData.USER_UUID);
        assertThat(notification.getValue().getNotificationEventType()).isEqualTo(NotificationEventType.FAILED);
        assertThat(notification.getValue().getPayload()).isEqualTo(ClusterNotifications.payload(service));
    }

    @ParameterizedTest
    @EnumSource(value = AnsibleJobStatus.class, names = {"PENDING", "PREPARING", "RUNNING"})
    void nonFinalEventsAreIgnoredAndKeepTheEntry(AnsibleJobStatus status) {
        var job = submit("CLUSTER_DELETE");

        handler.handle(ClusterTestData.event(ansibleJobId, status, "CLUSTER_DELETE", service, null));

        verifyNoInteractions(createFunctions, scaleFunctions, deleteFunctions);
        assertThat(registry.find(job.getKey())).isPresent();
    }

    @Test
    void duplicateFinalEventIsProcessedOnce() {
        submit("CLUSTER_DELETE");
        var event = ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_DELETE", service, null);

        handler.handle(event);
        handler.handle(event);

        verify(deleteFunctions, times(1)).completeDelete(any());
    }

    @Test
    void eventOfAnotherAnsibleJobIsIgnored() {
        var job = submit("CLUSTER_CREATE");

        handler.handle(ClusterTestData.event(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", service, null));

        verifyNoInteractions(createFunctions);
        assertThat(registry.find(job.getKey())).isPresent();
    }

    @Test
    void eventForUnknownClusterIsIgnored() {
        var otherService = ClusterTestData.clusterService(ClusterTestData.capability());

        handler.handle(ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", otherService, null));

        verifyNoInteractions(createFunctions, scaleFunctions, deleteFunctions);
    }

    @Test
    void failingCompletionDoesNotPropagate() {
        var job = submit("CLUSTER_CREATE");
        doThrow(new IllegalStateException("consul down")).when(createFunctions).completeInstall(any());

        assertThatCode(() -> handler.handle(
                ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", service, null)))
                .doesNotThrowAnyException();
        assertThat(registry.find(job.getKey())).isEmpty();
    }
}
