package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogContextProvider;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntryResult;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ServiceOperationRecorderTest {

    private final ChangeLogServiceImpl changeLog = mock(ChangeLogServiceImpl.class);
    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final ServiceOfferingVersionJpaRepository versions = mock(ServiceOfferingVersionJpaRepository.class);
    private final ServiceInstanceAasHandler aasHandler = mock(ServiceInstanceAasHandler.class);
    private final InstanceProvenanceService provenance = mock(InstanceProvenanceService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ChangeLogContextProvider> contextProviders = mock(ObjectProvider.class);
    private ServiceOperationRecorder recorder;

    private final UUID instanceId = UUID.randomUUID();
    private final UUID resourceId = UUID.randomUUID();
    private final UUID versionId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(contextProviders.orderedStream()).thenAnswer(i -> Stream.<ChangeLogContextProvider>empty());
        when(changeLog.appendBySlm(any(), any())).thenReturn(new ChangeLogEntryResult(UUID.randomUUID(), false, 1));
        when(persistence.getByIdUnfiltered(any())).thenReturn(Optional.empty());
        when(persistence.getOwnerGroups(any())).thenReturn(Set.of("/Org/A"));
        when(versions.findById(any())).thenReturn(Optional.empty());
        recorder = new ServiceOperationRecorder(changeLog, persistence, versions, aasHandler, provenance, contextProviders);
    }

    private DeploymentJobRun deployment() {
        var instance = new ServiceInstance(instanceId, List.of(), Map.of(), resourceId, UUID.randomUUID(),
                UUID.randomUUID(), versionId, List.of(), List.of());
        return new DeploymentJobRun(ServiceJobTestData.USER_UUID, instance,
                mock(org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder.class));
    }

    @Test
    void successfulDeploymentWritesEntryRecordsStateAndCreatesAas() {
        recorder.record(deployment(), ServiceJobTestData.event(jobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_DEPLOY, instanceId), recorder.before(deployment()));

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instanceId), entry.capture());
        assertThat(entry.getValue().getAction()).isEqualTo("DEPLOY");
        assertThat(entry.getValue().getJobId()).isEqualTo(jobId.toString());
        assertThat(entry.getValue().getEntryId())
                .isEqualTo(UUID.nameUUIDFromBytes(("job:" + jobId).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(entry.getValue().getDetails()).containsEntry("result", "SUCCESSFUL");
        verify(provenance).record(eq(instanceId), eq(resourceId), eq(versionId), eq("DEPLOYED"), any());
        verify(aasHandler).ensureAas(instanceId);
    }

    @Test
    void failedFirstDeploymentIsRecordedAsFailedWithoutAas() {
        recorder.record(deployment(), ServiceJobTestData.event(jobId, AnsibleJobStatus.FAILED,
                ServiceJobRun.CORRELATION_TYPE_DEPLOY, instanceId), recorder.before(deployment()));

        verify(provenance).record(eq(instanceId), eq(resourceId), eq(versionId), eq("FAILED"),
                eq(List.of("/users/" + ServiceJobTestData.USER_UUID)));
        verify(aasHandler, never()).ensureAas(any());
    }

    @Test
    void stateFollowsTheOperationEvenIfTheLogWriteFails() {
        when(changeLog.appendBySlm(any(), any())).thenThrow(new IllegalStateException("db down"));
        var run = new UndeploymentJobRun(ServiceJobTestData.USER_UUID, instanceId, resourceId);

        try {
            recorder.record(run, ServiceJobTestData.event(jobId, AnsibleJobStatus.SUCCESSFUL,
                    ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, instanceId), new ServiceOperationRecorder.Before("1.0"));
        } catch (IllegalStateException expected) {
            // the handler logs it; the state update still has to happen
        }
        verify(provenance).record(instanceId, null, null, "UNDEPLOYED", null);
    }

    @Test
    void entryOfAJobThatWasRecordedAlreadyIsNotWrittenAgain() {
        when(changeLog.exists(eq(instanceId), any())).thenReturn(true);
        var run = new UndeploymentJobRun(ServiceJobTestData.USER_UUID, instanceId, resourceId);

        recorder.record(run, ServiceJobTestData.event(jobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, instanceId), new ServiceOperationRecorder.Before(null));

        verify(changeLog, never()).appendBySlm(any(), any());
    }

    @Test
    void contextOfAProviderIsMergedIntoTheEntry() {
        var context = new ChangeLogEntry(UUID.randomUUID(), java.time.Instant.now(), "CTX", null, "req-7",
                UUID.randomUUID(), null, "diff/9", List.of(), List.of(), null, null, null, null, null, Map.of("k", "v"));
        when(contextProviders.orderedStream()).thenAnswer(i -> Stream.<ChangeLogContextProvider>of(j -> context));
        var run = new UndeploymentJobRun(ServiceJobTestData.USER_UUID, instanceId, resourceId);

        recorder.record(run, ServiceJobTestData.event(jobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, instanceId), new ServiceOperationRecorder.Before(null));

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instanceId), entry.capture());
        assertThat(entry.getValue().getAction()).isEqualTo("UNDEPLOY");
        assertThat(entry.getValue().getRequestRef()).isEqualTo("req-7");
        assertThat(entry.getValue().getDiffRef()).isEqualTo("diff/9");
        assertThat(entry.getValue().getChangeRequestId()).isEqualTo(context.getChangeRequestId());
        assertThat(entry.getValue().getDetails()).containsEntry("k", "v").containsEntry("result", "SUCCESSFUL");
    }

    @Test
    void orderOnBehalfOfMakesTheActorSystemAndCarriesChangeRequest() {
        var order = new org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder();
        order.setOnBehalfOf("user-sub-1");
        var cr = UUID.randomUUID();
        order.setChangeRequestId(cr);
        var run = new UndeploymentJobRun(ServiceJobTestData.USER_UUID, instanceId, resourceId);
        var instance = new ServiceInstance(instanceId, List.of(), Map.of(), resourceId, UUID.randomUUID(),
                UUID.randomUUID(), versionId, List.of(), List.of());
        var deployment = new DeploymentJobRun(ServiceJobTestData.USER_UUID, instance, order);

        recorder.record(deployment, ServiceJobTestData.event(jobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_DEPLOY, instanceId), new ServiceOperationRecorder.Before(null));

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instanceId), entry.capture());
        assertThat(entry.getValue().getActor().getType())
                .isEqualTo(org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType.SYSTEM);
        assertThat(entry.getValue().getDetails()).containsEntry("onBehalfOf", "user-sub-1");
        assertThat(entry.getValue().getChangeRequestId()).isEqualTo(cr);
    }

    @Test
    void undeploymentRecordsOnBehalfOfChangeRequestAndTheClientItCameThrough() {
        var run = new UndeploymentJobRun(ServiceJobTestData.USER_UUID, instanceId, resourceId);
        var cr = UUID.randomUUID();
        run.setOnBehalfOf("user-sub-2");
        run.setChangeRequestId(cr);
        run.setRequestedVia("mcp-server");

        recorder.record(run, ServiceJobTestData.event(jobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, instanceId), new ServiceOperationRecorder.Before(null));

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instanceId), entry.capture());
        assertThat(entry.getValue().getDetails()).containsEntry("onBehalfOf", "user-sub-2")
                .containsEntry("via", "mcp-server");
        assertThat(entry.getValue().getChangeRequestId()).isEqualTo(cr);
    }

    @Test
    void rollbackIsRecordedAsRollback() {
        var order = new org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder();
        order.setType(org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.ROLLBACK);
        var version = mock(org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion.class);
        when(version.getVersion()).thenReturn("1.0.0");
        when(version.getId()).thenReturn(versionId);
        var run = new org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun(
                ServiceJobTestData.USER_UUID, instanceId, order, resourceId, version);

        recorder.record(run, ServiceJobTestData.event(jobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UPDATE, instanceId), new ServiceOperationRecorder.Before("2.0.0"));

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instanceId), entry.capture());
        assertThat(entry.getValue().getAction()).isEqualTo("ROLLBACK");
    }
    @Test
    void aFailingContextProviderDoesNotCostTheEntry() {
        when(contextProviders.orderedStream()).thenAnswer(i -> Stream.<ChangeLogContextProvider>of(j -> { throw new IllegalStateException("boom"); }));
        var run = new UndeploymentJobRun(ServiceJobTestData.USER_UUID, instanceId, resourceId);

        recorder.record(run, ServiceJobTestData.event(jobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, instanceId), new ServiceOperationRecorder.Before(null));

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instanceId), entry.capture());
        assertThat(entry.getValue().getDetails()).containsEntry("contextError", "IllegalStateException");
        verify(provenance).record(instanceId, null, null, "UNDEPLOYED", null);
    }

    @Test
    void aCompletionErrorIsNotedInTheEntryAndTheStateStillFollows() {
        var run = new UndeploymentJobRun(ServiceJobTestData.USER_UUID, instanceId, resourceId);

        recorder.record(run, ServiceJobTestData.event(jobId, AnsibleJobStatus.SUCCESSFUL,
                ServiceJobRun.CORRELATION_TYPE_UNDEPLOY, instanceId), new ServiceOperationRecorder.Before(null), "ClientException");

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLog).appendBySlm(eq(instanceId), entry.capture());
        assertThat(entry.getValue().getDetails()).containsEntry("completionError", "ClientException");
        assertThat(entry.getValue().getSummary()).contains("completion failed");
        verify(provenance).record(instanceId, null, null, "UNDEPLOYED", null);
    }
}
