package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.clusters.ScaleDownOperation;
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
    private MultiHostCapabilityService service;
    private AnsibleAction action;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() {
        var submitter = mock(AnsibleJobSubmitter.class);
        ansibleJobId = UUID.randomUUID();
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenReturn(ClusterTestData.job(ansibleJobId));
        registry = new ClusterJobRegistry(submitter, ClusterTestData.JOB_TIMEOUT_MINUTES,
                ClusterTestData.STALE_GRACE_MINUTES);
        createFunctions = mock(ClusterCreateFunctions.class);
        scaleFunctions = mock(ClusterScaleFunctions.class);
        deleteFunctions = mock(ClusterDeleteFunctions.class);
        handler = new ClusterJobEventHandler(registry, createFunctions, scaleFunctions, deleteFunctions);
        var capability = ClusterTestData.capability();
        service = ClusterTestData.clusterService(capability);
        action = (AnsibleAction) capability.getActions().get(ActionType.INSTALL);
    }

    private ClusterJob submit(String correlationType) {
        var job = new ClusterJob(correlationType, service, ClusterTestData.USER_UUID);
        registry.submit(job, ClusterTestData.USER_TOKEN, action, null, new HashMap<>());
        return job;
    }

    @Test
    void isAnAnsibleJobEventHandlerForTheThreeClusterCorrelationTypes() {
        assertThat((AnsibleJobEventHandler) handler).isNotNull();
        assertThat(handler.correlationTypes()).containsExactlyInAnyOrder("CLUSTER_CREATE", "CLUSTER_SCALE", "CLUSTER_DELETE");
    }

    @Test
    void successfulCreateCompletesTheInstallWithArtifactData() {
        var job = submit("CLUSTER_CREATE");
        Map<String, Object> artifactData = Map.of("kube_conf", ClusterTestData.KUBE_CONF);

        handler.handle(ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", service, artifactData));

        verify(createFunctions).completeInstall(same(job), eq(artifactData));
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
    void failedJobRemovesTheEntryWithoutCompletion(AnsibleJobStatus status) {
        var job = submit("CLUSTER_CREATE");

        handler.handle(ClusterTestData.event(ansibleJobId, status, "CLUSTER_CREATE", service, null));

        verifyNoInteractions(createFunctions, scaleFunctions, deleteFunctions);
        assertThat(registry.find(job.getKey())).isEmpty();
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
        doThrow(new IllegalStateException("consul down")).when(createFunctions).completeInstall(any(), any());

        assertThatCode(() -> handler.handle(
                ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", service, null)))
                .doesNotThrowAnyException();
        assertThat(registry.find(job.getKey())).isEmpty();
    }
}
