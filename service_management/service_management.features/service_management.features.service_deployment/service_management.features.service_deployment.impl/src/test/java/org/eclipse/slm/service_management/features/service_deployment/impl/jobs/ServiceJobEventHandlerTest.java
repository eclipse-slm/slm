package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.ansible_service.service.client.events.AnsibleJobEventDispatcher;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.undeployment.ServiceUndeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ServiceJobEventHandlerTest {

    private ServiceJobRegistryTest.MutableClock clock;
    private ServiceJobRegistry registry;
    private ServiceDeploymentHandler deploymentHandler;
    private ServiceUpdateHandler updateHandler;
    private ServiceUndeploymentHandler undeploymentHandler;
    private ServiceJobEventHandler handler;
    private org.springframework.context.ApplicationEventPublisher publisher;
    private org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ServiceOperationRecorder recorder;
    private AnsibleAction action;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() {
        var submitter = mock(AnsibleJobSubmitter.class);
        clock = new ServiceJobRegistryTest.MutableClock();
        registry = new ServiceJobRegistry(submitter, JOB_TIMEOUT_MINUTES, STALE_GRACE_MINUTES, clock);
        deploymentHandler = mock(ServiceDeploymentHandler.class);
        updateHandler = mock(ServiceUpdateHandler.class);
        undeploymentHandler = mock(ServiceUndeploymentHandler.class);
        publisher = mock(org.springframework.context.ApplicationEventPublisher.class);
        recorder = mock(org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ServiceOperationRecorder.class);
        handler = new ServiceJobEventHandler(registry, deploymentHandler, updateHandler, undeploymentHandler,
                mock(org.eclipse.slm.service_management.features.service_deployment.impl.checks.ServiceCheckRunner.class),
                recorder,
                publisher);
        action = new AnsibleAction(REPO, "main", "deploy.yml", Set.of(ConnectionType.ssh));
        ansibleJobId = UUID.randomUUID();
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(job(ansibleJobId));
    }

    private static ServiceInstance instance() {
        return new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new ArrayList<>(), new ArrayList<>());
    }

    private <T extends ServiceJobRun> T submit(T run) {
        registry.submit(run, USER_TOKEN, action, UUID.randomUUID(), "docker_1", Map.of());
        return run;
    }

    private DeploymentJobRun submitDeployment() {
        return submit(new DeploymentJobRun(USER_UUID, instance(), new ServiceOrder()));
    }

    @Test
    void handlesTheServiceCorrelationTypesAndIsAcceptedByTheSharedDispatcher() {
        assertThat(handler.correlationTypes()).containsExactlyInAnyOrder("SERVICE_DEPLOY", "SERVICE_UPDATE",
                "SERVICE_UNDEPLOY", "SERVICE_CHECK");
        assertThatCode(() -> new AnsibleJobEventDispatcher(List.of(handler))).doesNotThrowAnyException();
    }

    @Test
    void successfulDeployEventCompletesTheDeployment() {
        var run = submitDeployment();
        var event = event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_DEPLOY", run.getServiceInstanceId());

        new AnsibleJobEventDispatcher(List.of(handler)).dispatch(event);

        verify(deploymentHandler).onDeploymentJobFinished(same(run), same(event));
        assertThat(registry.find(run.getKey())).isEmpty();
    }

    @Test
    void failedDeployEventIsHandedToTheDeploymentHandler() {
        var run = submitDeployment();
        var event = event(ansibleJobId, AnsibleJobStatus.CANCELED, "SERVICE_DEPLOY", run.getServiceInstanceId());

        handler.handle(event);

        verify(deploymentHandler).onDeploymentJobFinished(same(run), same(event));
    }

    @Test
    void updateAndUndeployEventsAreRoutedByType() {
        var instanceId = UUID.randomUUID();
        var version = new ServiceOfferingVersion(UUID.randomUUID(), new ServiceOffering(UUID.randomUUID()), "1",
                new DockerContainerDeploymentDefinition());
        var update = submit(new UpdateJobRun(USER_UUID, instanceId, new ServiceOrder(), UUID.randomUUID(), version));
        var undeploy = submit(new UndeploymentJobRun(USER_UUID, instanceId, UUID.randomUUID()));
        var updateEvent = event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_UPDATE", instanceId);
        var undeployEvent = event(ansibleJobId, AnsibleJobStatus.FAILED, "SERVICE_UNDEPLOY", instanceId);

        handler.handle(updateEvent);
        handler.handle(undeployEvent);

        verify(updateHandler).onUpdateJobFinished(same(update), same(updateEvent));
        verify(undeploymentHandler).onUndeploymentJobFinished(same(undeploy), same(undeployEvent));
        verifyNoInteractions(deploymentHandler);
    }

    @Test
    void duplicateFinalEventIsIgnored() {
        var run = submitDeployment();
        var event = event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_DEPLOY", run.getServiceInstanceId());

        handler.handle(event);
        handler.handle(event);

        verify(deploymentHandler, times(1)).onDeploymentJobFinished(any(), any());
    }

    @Test
    void nonFinalEventsAreIgnoredAndKeepTheRun() {
        var run = submitDeployment();

        for (var status : List.of(AnsibleJobStatus.PENDING, AnsibleJobStatus.PREPARING, AnsibleJobStatus.RUNNING)) {
            handler.handle(event(ansibleJobId, status, "SERVICE_DEPLOY", run.getServiceInstanceId()));
        }

        verifyNoInteractions(deploymentHandler);
        assertThat(registry.find(run.getKey())).containsSame(run);
    }

    @Test
    void eventOfUnknownServiceInstanceIsIgnored() {
        submitDeployment();

        handler.handle(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_DEPLOY", UUID.randomUUID()));

        verifyNoInteractions(deploymentHandler);
    }

    @Test
    void eventOfOtherAnsibleJobIsIgnored() {
        var run = submitDeployment();

        handler.handle(event(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL, "SERVICE_DEPLOY", run.getServiceInstanceId()));

        verifyNoInteractions(deploymentHandler);
        assertThat(registry.find(run.getKey())).containsSame(run);
    }

    @Test
    void eventAfterStaleCleanupIsIgnored() {
        var run = submitDeployment();
        clock.advance(java.time.Duration.ofDays(1));
        registry.removeStaleJobs();

        handler.handle(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_DEPLOY", run.getServiceInstanceId()));

        verifyNoInteractions(deploymentHandler);
    }

    @Test
    void failingCompletionDoesNotPropagate() {
        var run = submitDeployment();
        doThrow(new IllegalStateException("token=secret")).when(deploymentHandler).onDeploymentJobFinished(any(), any());

        assertThatCode(() -> handler.handle(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_DEPLOY",
                run.getServiceInstanceId()))).doesNotThrowAnyException();
        assertThat(registry.find(run.getKey())).isEmpty();
    }
    @Test
    void deployUpdateAndUndeployAreRecordedInTheChangeLogButChecksAreNot() {
        var instanceId = UUID.randomUUID();
        var version = new ServiceOfferingVersion(UUID.randomUUID(), new ServiceOffering(UUID.randomUUID()), "1",
                new DockerContainerDeploymentDefinition());
        var deploy = submit(new DeploymentJobRun(USER_UUID, instance(), new ServiceOrder()));
        handler.handle(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_DEPLOY", deploy.getServiceInstanceId()));
        verify(recorder).record(same(deploy), any(), any(), org.mockito.ArgumentMatchers.isNull());

        var update = submit(new UpdateJobRun(USER_UUID, instanceId, new ServiceOrder(), UUID.randomUUID(), version));
        handler.handle(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_UPDATE", instanceId));
        verify(recorder).record(same(update), any(), any(), org.mockito.ArgumentMatchers.isNull());

        var undeploy = submit(new UndeploymentJobRun(USER_UUID, instanceId, UUID.randomUUID()));
        handler.handle(event(ansibleJobId, AnsibleJobStatus.FAILED, "SERVICE_UNDEPLOY", instanceId));
        verify(recorder).record(same(undeploy), any(), any(), org.mockito.ArgumentMatchers.isNull());

        var check = submit(new org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckJobRun(USER_UUID, instanceId, new java.util.concurrent.CompletableFuture<>()));
        handler.handle(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_CHECK", instanceId));
        verify(recorder, never()).before(same(check));
        verify(recorder, times(3)).record(any(), any(), any(), any());
    }

    @Test
    void theEntryIsWrittenEvenIfTheCompletionLogicFails() {
        var run = submitDeployment();
        doThrow(new IllegalStateException("token=secret")).when(deploymentHandler).onDeploymentJobFinished(any(), any());

        handler.handle(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_DEPLOY", run.getServiceInstanceId()));

        verify(recorder).record(same(run), any(), any(), org.mockito.ArgumentMatchers.eq("IllegalStateException"));
    }
    @Test
    void aRollbackIsAnnouncedAsRollbackAndAnUpdateAsUpdate() {
        var instanceId = UUID.randomUUID();
        var version = new ServiceOfferingVersion(UUID.randomUUID(), new ServiceOffering(UUID.randomUUID()), "1",
                new DockerContainerDeploymentDefinition());
        var rollbackOrder = new ServiceOrder();
        rollbackOrder.setType(org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType.ROLLBACK);
        submit(new UpdateJobRun(USER_UUID, instanceId, rollbackOrder, UUID.randomUUID(), version));
        handler.handle(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_UPDATE", instanceId));
        submit(new UpdateJobRun(USER_UUID, instanceId, new ServiceOrder(), UUID.randomUUID(), version));
        handler.handle(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_UPDATE", instanceId));

        var events = org.mockito.ArgumentCaptor.forClass(
                org.eclipse.slm.service_management.features.service_deployment.api.events.ServiceOperationFinishedEvent.class);
        verify(publisher, times(2)).publishEvent(events.capture());
        assertThat(events.getAllValues()).extracting(e -> e.getOperationType().name()).containsExactly("ROLLBACK", "UPDATE");
    }
}
