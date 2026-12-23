package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterMemberType;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.remote_access.RemoteAccessDTOReadMinimal;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.cluster_capabilities.ScaleDownOperation;
import org.eclipse.slm.resource_management.features.cluster_capabilities.ScaleUpOperation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClusterScaleFunctionsTest {

    private ClusterFunctionsFixture fixture;
    private ClusterScaleFunctions functions;
    private ClusterCapabilityService service;
    private UUID clusterUuid;
    private UUID resourceId;
    private UUID remoteAccessId;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ClusterFunctionsFixture();
        functions = fixture.scaleFunctions();
        service = ClusterTestData.clusterService(ClusterTestData.capability());
        service.setStatus(CapabilityServiceStatus.READY);
        clusterUuid = service.getServiceId();
        resourceId = UUID.randomUUID();
        remoteAccessId = UUID.randomUUID();
        when(fixture.clusterCapabilityServicePersistence.getById(clusterUuid)).thenReturn(Optional.of(service));
        var remoteAccess = mock(RemoteAccessDTOReadMinimal.class);
        when(remoteAccess.getId()).thenReturn(remoteAccessId);
        when(fixture.remoteAccessManager.getRemoteAccessesOfResource(any(), any()))
                .thenReturn(List.of(remoteAccess));
    }

    @Test
    void scaleUpSubmitsScaleUpActionForTheResourceToAdd() throws Exception {
        var ansibleJobId = functions.scaleUp(ClusterTestData.jwt(), clusterUuid, resourceId);

        var submitted = fixture.captureSubmit();
        assertThat(submitted.token()).isEqualTo(ClusterTestData.USER_TOKEN);
        assertThat(submitted.action().playbook()).isEqualTo("scale-up.yml");
        assertThat(submitted.action().timeoutMinutes()).isEqualTo(ClusterTestData.JOB_TIMEOUT_MINUTES);
        assertThat(submitted.targets()).extracting(AnsibleJobTargetDTO::resourceId).contains(resourceId);
        assertThat(submitted.serviceName()).isNull();
        assertThat(submitted.vars()).containsOnly(
                Map.entry("resource_service_id", service.getServiceName()),
                Map.entry("resource_to_add_service_id", remoteAccessId.toString()),
                Map.entry("supported_connection_types", List.of("ssh")));
        assertThat(submitted.correlation().type()).isEqualTo("CLUSTER_SCALE");
        assertThat(submitted.correlation().id()).isEqualTo(service.getServiceId().toString());
        assertThat(ansibleJobId).isEqualTo(fixture.ansibleJobId);
        var clusterJob = fixture.registry.find("CLUSTER_SCALE:" + service.getServiceId()).orElseThrow();
        assertThat(clusterJob.getScaleOperation()).isInstanceOf(ScaleUpOperation.class);
        assertThat(clusterJob.getScaleOperation().getResourceId()).isEqualTo(resourceId);
        assertThat(clusterJob.getUserUuid()).isEqualTo(ClusterTestData.USER_UUID);
    }

    @Test
    void scaleDownSubmitsScaleDownActionForTheResourceToRemove() throws Exception {
        functions.scaleDown(ClusterTestData.jwt(), clusterUuid, resourceId);

        var submitted = fixture.captureSubmit();
        assertThat(submitted.action().playbook()).isEqualTo("scale-down.yml");
        assertThat(submitted.targets()).extracting(AnsibleJobTargetDTO::resourceId).contains(resourceId);
        assertThat(submitted.secretOutputPath()).isNull();
        assertThat(submitted.serviceName()).isNull();
        assertThat(submitted.vars()).containsOnly(
                Map.entry("resource_service_id", service.getServiceName()),
                Map.entry("resource_to_add_service_id", remoteAccessId.toString()),
                Map.entry("supported_connection_types", List.of("ssh")));
        assertThat(submitted.correlation().type()).isEqualTo("CLUSTER_SCALE");
        var clusterJob = fixture.registry.find("CLUSTER_SCALE:" + service.getServiceId()).orElseThrow();
        assertThat(clusterJob.getScaleOperation()).isInstanceOf(ScaleDownOperation.class);
    }

    @Test
    void scaleDownTargetsTheMembersAndMarksTheRemovedResourceAsScaleTarget() throws Exception {
        var member1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var member2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
        service.getMemberMapping().put(member2, "worker");
        service.getMemberMapping().put(member1, "worker");
        service.getMemberMapping().put(resourceId, "worker");

        functions.scaleDown(ClusterTestData.jwt(), clusterUuid, resourceId);

        var submitted = fixture.captureSubmit();
        assertThat(submitted.targets()).containsExactly(AnsibleJobTargetDTO.of(member1, "worker"),
                AnsibleJobTargetDTO.of(member2, "worker"), AnsibleJobTargetDTO.of(resourceId, "worker", "scale_target"));
    }

    @Test
    void scaleUpAddsTheNewResourceWithMemberTypeAndScaleTargetToTheMembers() throws Exception {
        var member1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        service.getMemberMapping().put(member1, "worker");

        functions.scaleUp(ClusterTestData.jwt(), clusterUuid, resourceId);

        var submitted = fixture.captureSubmit();
        assertThat(submitted.targets()).hasSize(2);
        assertThat(submitted.targets().get(0)).isEqualTo(AnsibleJobTargetDTO.of(member1, "worker"));
        assertThat(submitted.targets().get(1).resourceId()).isEqualTo(resourceId);
        assertThat(submitted.targets().get(1).groups()).endsWith("scale_target").hasSize(2);
    }

    @Test
    void scaleUpUsesTheFirstScalableMemberType() throws Exception {
        service.getCapability().setClusterMemberTypes(List.of(
                new ClusterMemberType("k3s_server", "Server", 1, false),
                new ClusterMemberType("k3s_agent", "Agent", 0, true)));

        functions.scaleUp(ClusterTestData.jwt(), clusterUuid, resourceId);

        var submitted = fixture.captureSubmit();
        assertThat(submitted.targets()).contains(AnsibleJobTargetDTO.of(resourceId, "k3s_agent", "scale_target"));
        var scaleOperation = (ScaleUpOperation) fixture.registry.find("CLUSTER_SCALE:" + service.getServiceId())
                .orElseThrow().getScaleOperation();
        assertThat(scaleOperation.getClusterMemberType().getName()).isEqualTo("k3s_agent");
    }

    @Test
    void scaleUpOfClusterWithoutScalableMemberTypeStartsNoJob() throws Exception {
        service.getCapability().setClusterMemberTypes(List.of(new ClusterMemberType("k3s_server", "Server", 1, false)));

        assertThat(functions.scaleUp(ClusterTestData.jwt(), clusterUuid, resourceId)).isNull();
        verifyNoInteractions(fixture.submitter);
    }

    @Test
    void scaleUpOfResourceWithoutRemoteAccessFailsWithoutJob() {
        var otherResource = UUID.randomUUID();
        when(fixture.remoteAccessManager.getRemoteAccessesOfResource(any(), any())).thenReturn(List.of());

        assertThatThrownBy(() -> functions.scaleUp(ClusterTestData.jwt(), clusterUuid, otherResource))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(fixture.submitter);
    }

    @ParameterizedTest
    @EnumSource(value = CapabilityServiceStatus.class, names = "READY", mode = EnumSource.Mode.EXCLUDE)
    void scaleOfClusterThatIsNotReadyIsRejectedWithoutJob(CapabilityServiceStatus status) {
        service.setStatus(status);

        assertThatThrownBy(() -> functions.scaleUp(ClusterTestData.jwt(), clusterUuid, resourceId))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> functions.scaleDown(ClusterTestData.jwt(), clusterUuid, resourceId))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(fixture.submitter);
    }

    @Test
    void scaleOfUnknownClusterStartsNoJob() throws Exception {
        assertThat(functions.scaleUp(ClusterTestData.jwt(), UUID.randomUUID(), resourceId)).isNull();
        verifyNoInteractions(fixture.submitter);
    }

    @Test
    void completeScaleAppliesTheScaleOperationAndNotifiesTheUser() {
        var clusterJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_SCALE, service, ClusterTestData.USER_UUID);
        var scaleOperation = new ScaleDownOperation(resourceId);
        clusterJob.setScaleOperation(scaleOperation);
        service.getMemberMapping().put(resourceId, "worker");

        functions.completeScale(clusterJob);

        assertThat(service.getMemberMapping()).doesNotContainKey(resourceId);
        verify(fixture.clusterCapabilityServicePersistence).update(service);
        var notification = ArgumentCaptor.forClass(NotificationEventMessage.class);
        verify(fixture.notificationMessageSender).sendMessage(notification.capture());
        assertThat(notification.getValue().getUserId()).isEqualTo(ClusterTestData.USER_UUID);
        assertThat(notification.getValue().getNotificationEventType()).isEqualTo(NotificationEventType.MODIFIED);
        assertThat(notification.getValue().getPayload()).isEqualTo(ClusterNotifications.payload(service));
    }
}
