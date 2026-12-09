package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.HashMap;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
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

    @ParameterizedTest
    @ValueSource(strings = {"CLUSTER_CREATE", "CLUSTER_SCALE"})
    void deleteWhileACreateOrScaleJobRunsIsRejected(String runningOperation) {
        var action = (AnsibleAction) service.getCapability().getActions().get(ActionType.INSTALL);
        fixture.registry.submit(new ClusterJob(runningOperation, service, ClusterTestData.USER_UUID),
                ClusterTestData.USER_TOKEN, action, List.of(), new HashMap<>(), null);

        assertThatThrownBy(() -> fixture.deleteFunctions().delete(ClusterTestData.jwt(), clusterUuid))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(fixture.registry.find("CLUSTER_DELETE:" + clusterUuid)).isEmpty();
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
        verify(fixture.clusterCapabilityServicePersistence, never()).update(any());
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
        // no job runner policy is granted access to cluster secrets any more: nothing to remove (and getPolicy of a
        // non-existing policy would throw before the cleanup)
        verify(acl, never()).removeRuleFromPolicy(anyString(), anyString());
        verify(acl, never()).getPolicy(anyString());
    }
}
