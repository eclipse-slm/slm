package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Value;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClusterDeleteFunctionsTest {

    private ClusterFunctionsFixture fixture;
    private MultiHostCapabilityService service;
    private UUID clusterUuid;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ClusterFunctionsFixture();
        service = ClusterTestData.clusterService(ClusterTestData.capability());
        service.setStatus(CapabilityServiceStatus.READY);
        clusterUuid = UUID.fromString(service.getId());
        when(fixture.multiHostConsulClient.getMultiHostCapabilityServiceOfUser(clusterUuid)).thenReturn(Optional.of(service));
    }

    @Test
    void deleteSubmitsUninstallActionAndSetsStatusUninstall() throws Exception {
        fixture.deleteFunctions("awx").delete(ClusterTestData.jwt(), clusterUuid);

        var submitted = fixture.captureSubmit();
        assertThat(submitted.token()).isEqualTo(ClusterTestData.USER_TOKEN);
        assertThat(submitted.action().playbook()).isEqualTo("uninstall.yml");
        assertThat(submitted.action().timeoutMinutes()).isEqualTo(ClusterTestData.JOB_TIMEOUT_MINUTES);
        assertThat(submitted.resourceId()).isNull();
        assertThat(submitted.serviceName()).isNull();
        assertThat(submitted.vars()).containsOnly(
                Map.entry("resource_id", service.getId()),
                Map.entry("service_name", service.getServiceName()),
                Map.entry("supported_connection_types", List.of("ssh")));
        assertThat(submitted.correlation().type()).isEqualTo("CLUSTER_DELETE");
        assertThat(submitted.correlation().id()).isEqualTo(service.getId());
        assertThat(service.getStatus()).isEqualTo(CapabilityServiceStatus.UNINSTALL);
        verify(fixture.multiHostConsulClient).updateMultiHostCapabilityService(service);
        var clusterJob = fixture.registry.find("CLUSTER_DELETE:" + service.getId()).orElseThrow();
        assertThat(clusterJob.getAnsibleJobId()).isEqualTo(fixture.ansibleJobId);
        assertThat(clusterJob.getUserUuid()).isEqualTo(ClusterTestData.USER_UUID);
    }

    @Test
    void deleteOfUnknownClusterStartsNoJob() throws Exception {
        fixture.deleteFunctions("awx").delete(ClusterTestData.jwt(), UUID.randomUUID());

        verifyNoInteractions(fixture.submitter);
        verify(fixture.multiHostConsulClient, never()).updateMultiHostCapabilityService(any());
    }

    @Test
    void completeDeleteRemovesVaultAndConsulDataUsingTheConfiguredJobRunnerPolicy() throws Exception {
        var clusterJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_DELETE, service, ClusterTestData.USER_UUID);

        fixture.deleteFunctions("ansible-job-runner").completeDelete(clusterJob);

        var id = service.getId();
        verify(fixture.vaultAdminClient.acl()).removeRuleFromPolicy("ansible-job-runner", "resources/data/" + id);
        verify(fixture.vaultAdminClient.acl(), never()).removeRuleFromPolicy("awx", "resources/data/" + id);
        verify(fixture.resourcesKv).deleteSecretFromKvEngine(id);
        verify(fixture.vaultAdminClient.acl()).deletePolicy("policy_resource_" + id);
        verify(fixture.vaultAdminClient.acl()).deleteGroupByName("group_resource_" + id);
        verify(fixture.multiHostConsulClient).removeMultiHostCapabilityService(service.getServiceId());
        var notification = ArgumentCaptor.forClass(NotificationEventMessage.class);
        verify(fixture.notificationMessageSender).sendMessage(notification.capture());
        assertThat(notification.getValue().getUserId()).isEqualTo(ClusterTestData.USER_UUID);
        assertThat(notification.getValue().getNotificationEventType()).isEqualTo(NotificationEventType.DELETED);
    }

    @Test
    void jobRunnerPolicyIsReadFromConfigurationWithDefaultAwx() {
        var parameter = Arrays.stream(ClusterDeleteFunctions.class.getConstructors()[0].getParameters())
                .filter(p -> p.isAnnotationPresent(Value.class))
                .findFirst().orElseThrow();

        assertThat(parameter.getType()).isEqualTo(String.class);
        assertThat(parameter.getAnnotation(Value.class).value()).isEqualTo("${vault.policy.job-runner:awx}");
    }
}
