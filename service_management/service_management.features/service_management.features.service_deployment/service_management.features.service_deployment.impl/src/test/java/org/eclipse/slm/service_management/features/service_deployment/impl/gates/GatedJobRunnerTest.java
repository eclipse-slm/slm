package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import java.util.List;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobLifecycle;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobStart;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobStartRefusedException;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyViolationException;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_deployment.impl.undeployment.ServiceUndeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.jwt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

class GatedJobRunnerTest {

    private static final Instant NOW = Instant.parse("2026-12-17T08:00:00Z");

    private GatedServiceJobJpaRepository jobs;
    private ProductionWindows windows;
    private JobGateService jobGateService;
    private ServiceDeploymentHandler deploymentHandler;
    private ServiceUpdateHandler updateHandler;
    private ServiceUndeploymentHandler undeploymentHandler;
    private ServiceInstancePersistence persistence;
    private ServiceOfferingVersionHandler versionHandler;
    private ServiceJobRegistry registry;
    private GatedJobRunner runner;
    private final RequesterRights rights = mock(RequesterRights.class);
    private final OfferingDependencyChecker dependencyChecker = mock(OfferingDependencyChecker.class);
    private final java.util.List<GatedJobLifecycle> lifecycles = new ArrayList<>();
    private final UUID profileId = UUID.randomUUID();
    private ServiceInstance instance;
    private final ServiceOfferingVersion version = mock(ServiceOfferingVersion.class);
    private final ServiceOrder startedOrder = new ServiceOrder(UUID.randomUUID());
    private final org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken system = jwt();

    @BeforeEach
    void setUp() throws Exception {
        jobs = mock(GatedServiceJobJpaRepository.class);
        when(jobs.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        windows = mock(ProductionWindows.class);
        jobGateService = mock(JobGateService.class);
        deploymentHandler = mock(ServiceDeploymentHandler.class);
        updateHandler = mock(ServiceUpdateHandler.class);
        undeploymentHandler = mock(ServiceUndeploymentHandler.class);
        persistence = mock(ServiceInstancePersistence.class);
        versionHandler = mock(ServiceOfferingVersionHandler.class);
        registry = mock(ServiceJobRegistry.class);
        runner = new GatedJobRunner(jobs, windows, jobGateService, deploymentHandler, updateHandler,
                undeploymentHandler, persistence, versionHandler, () -> system, registry, lifecycles, dependencyChecker,
                rights, Clock.fixed(NOW, ZoneOffset.UTC));
        instance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new ArrayList<>(), new ArrayList<>());
        when(persistence.getByIdUnfiltered(instance.getId())).thenReturn(Optional.of(instance));
        when(versionHandler.getServiceOfferingVersionById(any(), any())).thenReturn(version);
        when(registry.find(any())).thenReturn(Optional.empty());
        var updateRun = mock(UpdateJobRun.class);
        when(updateRun.getServiceOrder()).thenReturn(startedOrder);
        when(updateHandler.updateServiceInstance(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(updateRun);
        var deploymentRun = mock(DeploymentJobRun.class);
        when(deploymentRun.getServiceOrder()).thenReturn(startedOrder);
        when(deploymentHandler.deployServiceOfferingToResource(any(), any(), any())).thenReturn(deploymentRun);
    }

    private GatedServiceJob job(GatedJobType type) {
        var job = new GatedServiceJob(UUID.randomUUID());
        job.setType(type);
        job.setState(GatedJobState.WAITING);
        job.setResourceId(instance.getResourceId());
        job.setServiceInstanceId(instance.getId());
        job.setServiceOfferingId(instance.getServiceOfferingId());
        job.setServiceOfferingVersionId(UUID.randomUUID());
        job.setDeploymentCapabilityServiceId(UUID.randomUUID());
        job.setProfileId(profileId);
        job.setRequestedBy("user-1");
        job.setChangeRequestId(UUID.randomUUID());
        job.setOwners(java.util.List.of("/groups/line-1"));
        job.setReason("fix");
        job.setDeadline(Date.from(NOW.plusSeconds(3600)));
        when(jobs.findById(job.getId())).thenReturn(Optional.of(job));
        return job;
    }

    private void windowOpen(boolean open) {
        when(windows.stateOf(instance.getResourceId(), profileId)).thenReturn(Optional.of(new ProductionWindowState(
                instance.getResourceId(), profileId, open, open ? "open" : "closed", null,
                open ? null : NOW.plusSeconds(600), 60, 60)));
    }

    @Test
    void timesOutAfterDeadline() {
        var job = job(GatedJobType.UPDATE);
        job.setDeadline(Date.from(NOW));
        runner.process(job);
        verify(jobGateService).finish(eq(job), eq(GatedJobState.TIMED_OUT), any(), eq(JobGateEventType.GATE_TIMEOUT), any());
        verifyNoInteractions(windows);
    }

    @Test
    void failsWhenProfileIsGone() {
        var job = job(GatedJobType.UPDATE);
        job.setProfileId(UUID.randomUUID());
        runner.process(job);
        verify(jobGateService).finish(eq(job), eq(GatedJobState.FAILED), any(), eq(JobGateEventType.GATE_FAILED), any());
    }

    @Test
    void keepsWaitingWhileTheWindowIsUnknown() {
        var job = job(GatedJobType.UPDATE);
        when(windows.stateOf(any(), any())).thenThrow(new ProductionWindows.UnavailableException("down"));
        runner.process(job);
        assertThat(job.getState()).isEqualTo(GatedJobState.WAITING);
        assertThat(job.getLastEvaluation()).contains("unknown");
        verify(jobs).save(job);
        verifyNoInteractions(updateHandler, jobGateService);
    }

    @Test
    void staysWaitingWhileClosed() {
        var job = job(GatedJobType.UPDATE);
        windowOpen(false);
        runner.process(job);
        assertThat(job.getLastEvaluation()).isEqualTo("closed");
        assertThat(job.getNextWindowStart().toInstant()).isEqualTo(NOW.plusSeconds(600));
        verify(jobs).save(job);
        verifyNoInteractions(updateHandler, jobGateService);
    }

    @Test
    void evaluatesOnlyWhenDue() {
        var job = job(GatedJobType.UPDATE);
        job.setLastEvaluatedAt(Date.from(NOW.minusSeconds(30)));
        runner.process(job);
        verifyNoInteractions(windows);

        // the next window start is reached before the poll interval is over
        job.setNextWindowStart(Date.from(NOW.minusSeconds(1)));
        windowOpen(false);
        runner.process(job);
        verify(windows).stateOf(any(), any());
    }

    @Test
    void failsWhenTheRequesterLostARight() throws Exception {
        var job = job(GatedJobType.UPDATE);
        windowOpen(true);
        org.mockito.Mockito.doThrow(new GatedJobStartRefusedException("the requester no longer has the role slm-operator"))
                .when(rights).check(job);
        runner.process(job);
        verify(jobGateService).finish(eq(job), eq(GatedJobState.FAILED), any(), eq(JobGateEventType.GATE_FAILED),
                eq("Start refused: the requester no longer has the role slm-operator"));
        verifyNoInteractions(updateHandler);
    }

    @Test
    void keepsWaitingWhileTheRightsAreUnknown() throws Exception {
        var job = job(GatedJobType.UPDATE);
        windowOpen(true);
        org.mockito.Mockito.doThrow(new IllegalStateException("connection refused")).when(rights).check(job);
        runner.process(job);
        assertThat(job.getState()).isEqualTo(GatedJobState.WAITING);
        assertThat(job.getLastEvaluation()).contains("rights of the requester");
        verify(jobs).save(job);
        verifyNoInteractions(updateHandler, jobGateService);
    }

    @Test
    void startsUpdateWithTheStoredOptionValues() throws Exception {
        var job = job(GatedJobType.UPDATE);
        job.setServiceOptionValues(List.of(new ServiceOptionValue("app|LIMIT", 7)));
        windowOpen(true);
        runner.process(job);
        verify(updateHandler).updateServiceInstance(system, instance, version, ServiceOrderType.UPDATE, "fix",
                "user-1", job.getChangeRequestId(), List.of(new ServiceOptionValue("app|LIMIT", 7)));
    }

    @Test
    void startsUpdateAsSystemOnBehalfOfRequester() throws Exception {
        var job = job(GatedJobType.ROLLBACK);
        windowOpen(true);
        runner.process(job);
        verify(updateHandler).updateServiceInstance(system, instance, version, ServiceOrderType.ROLLBACK, "fix",
                "user-1", job.getChangeRequestId(), null);
        verify(jobGateService).finish(eq(job), eq(GatedJobState.STARTED), any(), eq(JobGateEventType.GATE_OPENED), any());
        assertThat(job.getServiceOrderId()).isEqualTo(startedOrder.getId());
    }

    @Test
    void startsDeploymentWithStoredOrder() throws Exception {
        var job = job(GatedJobType.DEPLOY);
        windowOpen(true);
        runner.process(job);
        var order = ArgumentCaptor.forClass(ServiceOrder.class);
        verify(deploymentHandler).deployServiceOfferingToResource(eq(system), eq(version), order.capture());
        assertThat(order.getValue().getServiceInstanceId()).isEqualTo(instance.getId());
        assertThat(order.getValue().getDeploymentCapabilityServiceId()).isEqualTo(job.getDeploymentCapabilityServiceId());
        assertThat(order.getValue().getOnBehalfOf()).isEqualTo("user-1");
        assertThat(order.getValue().getChangeRequestId()).isEqualTo(job.getChangeRequestId());
        assertThat(order.getValue().getOwners()).isEqualTo(job.getOwners());
        assertThat(job.getServiceOrderId()).isEqualTo(startedOrder.getId());
    }

    @Test
    void startsUndeployment() throws Exception {
        var job = job(GatedJobType.UNDEPLOY);
        windowOpen(true);
        runner.process(job);
        verify(undeploymentHandler).deleteService(system, instance, job.getRequestedBy(), job.getChangeRequestId());
    }

    @Test
    void waitsWhileSameKindOfJobRuns() throws Exception {
        var job = job(GatedJobType.UPDATE);
        windowOpen(true);
        when(registry.find(ServiceJobRun.key(ServiceJobRun.CORRELATION_TYPE_UPDATE, instance.getId().toString())))
                .thenReturn(Optional.of(mock(ServiceJobRun.class)));
        runner.process(job);
        verifyNoInteractions(updateHandler, jobGateService);
        assertThat(job.getLastEvaluation()).contains("is running");
    }

    @Test
    void failsWhenStartIsRefused() throws Exception {
        var job = job(GatedJobType.UPDATE);
        windowOpen(true);
        when(updateHandler.updateServiceInstance(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "no successful order"));
        runner.process(job);
        verify(jobGateService).finish(eq(job), eq(GatedJobState.FAILED), any(), eq(JobGateEventType.GATE_FAILED),
                startsWith("Starting the job failed: no successful order"));
    }

    @Test
    void checksDependenciesAgainWhenReleasedAndFailsOnViolation() throws Exception {
        var job = job(GatedJobType.ROLLBACK);
        windowOpen(true);
        when(dependencyChecker.checkVersionChangeAndEnforceOnBehalf(eq(instance), eq(version), any()))
                .thenThrow(new OfferingDependencyViolationException("would break agent", java.util.List.of()));
        runner.process(job);
        verify(updateHandler, never()).updateServiceInstance(any(), any(), any(), any(), any(), any(), any(), any());
        verify(jobGateService).finish(eq(job), eq(GatedJobState.FAILED), any(), eq(JobGateEventType.GATE_FAILED),
                eq("Starting the job failed: would break agent"));
    }

    @Test
    void checksDependenciesOfADeploymentAgainWhenReleased() throws Exception {
        var job = job(GatedJobType.DEPLOY);
        windowOpen(true);
        when(dependencyChecker.checkAndEnforceOnBehalf(eq(version), eq(job.getResourceId()), any()))
                .thenThrow(new OfferingDependencyViolationException("model server missing", java.util.List.of()));
        runner.process(job);
        verify(deploymentHandler, never()).deployServiceOfferingToResource(any(), any(), any());
        verify(jobGateService).finish(eq(job), eq(GatedJobState.FAILED), any(), eq(JobGateEventType.GATE_FAILED),
                eq("Starting the job failed: model server missing"));
    }

    @Test
    void failsWhenInstanceIsGone() {
        var job = job(GatedJobType.UNDEPLOY);
        when(persistence.getByIdUnfiltered(instance.getId())).thenReturn(Optional.empty());
        windowOpen(true);
        runner.process(job);
        verify(jobGateService).finish(eq(job), eq(GatedJobState.FAILED), any(), eq(JobGateEventType.GATE_FAILED), any());
    }

    @Test
    void lifecycleRunsAroundTheStart() throws Exception {
        var calls = new ArrayList<String>();
        lifecycles.add(lifecycle(calls, "outer", false));
        lifecycles.add(lifecycle(calls, "inner", false));
        setUp2();
        var job = job(GatedJobType.UPDATE);
        windowOpen(true);
        doAnswer(i -> { calls.add("start"); return mockUpdateRun(); })
                .when(updateHandler).updateServiceInstance(any(), any(), any(), any(), any(), any(), any(), any());
        runner.process(job);
        assertThat(calls).containsExactly("outer>", "inner>", "start", "<inner", "<outer");
        verify(jobGateService).finish(eq(job), eq(GatedJobState.STARTED), any(), any(), any());
    }

    @Test
    void lifecycleCanRefuseTheStart() throws Exception {
        lifecycles.add(lifecycle(new ArrayList<>(), "cr", true));
        setUp2();
        var job = job(GatedJobType.UPDATE);
        windowOpen(true);
        runner.process(job);
        verify(updateHandler, never()).updateServiceInstance(any(), any(), any(), any(), any(), any(), any(), any());
        verify(jobGateService).finish(eq(job), eq(GatedJobState.FAILED), any(), eq(JobGateEventType.GATE_FAILED),
                eq("Start refused: change request no longer executing"));
    }

    private void setUp2() {
        runner = new GatedJobRunner(jobs, windows, jobGateService, deploymentHandler, updateHandler,
                undeploymentHandler, persistence, versionHandler, () -> system, registry, lifecycles,
                dependencyChecker, rights, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private UpdateJobRun mockUpdateRun() {
        var run = mock(UpdateJobRun.class);
        when(run.getServiceOrder()).thenReturn(startedOrder);
        return run;
    }

    private static GatedJobLifecycle lifecycle(java.util.List<String> calls, String name, boolean refuse) {
        return new GatedJobLifecycle() {
            @Override
            public void aroundStart(GatedServiceJob job, GatedJobStart start) throws Exception {
                if (refuse) {
                    throw new GatedJobStartRefusedException("change request no longer executing");
                }
                calls.add(name + ">");
                start.start();
                calls.add("<" + name);
            }

            @Override
            public void onEndedWithoutStart(GatedServiceJob job) {
            }
        };
    }

    @Test
    void ignoresJobsNoLongerWaiting() {
        var job = job(GatedJobType.UPDATE);
        job.setState(GatedJobState.CANCELLED);
        runner.process(job);
        verifyNoInteractions(windows, jobGateService);
    }

    @Test
    void cancelledMeanwhileIsNotStarted() throws Exception {
        var job = job(GatedJobType.UPDATE);
        windowOpen(true);
        // a cancel saved a newer version of the job between loading and claiming it
        when(jobs.saveAndFlush(any())).thenThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException(
                GatedServiceJob.class, job.getId()));

        runner.process(job);

        verifyNoInteractions(updateHandler);
        verify(jobGateService, never()).finish(any(), any(), any(), any(), any());
    }

    @Test
    void jobIsClaimedAsStartingBeforeItStarts() throws Exception {
        var job = job(GatedJobType.UPDATE);
        windowOpen(true);
        var stateAtStart = new java.util.concurrent.atomic.AtomicReference<GatedJobState>();
        when(updateHandler.updateServiceInstance(any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(i -> {
            stateAtStart.set(job.getState());
            var run = mock(UpdateJobRun.class);
            when(run.getServiceOrder()).thenReturn(startedOrder);
            return run;
        });

        runner.process(job);

        assertThat(stateAtStart.get()).isEqualTo(GatedJobState.STARTING);
        verify(jobGateService).finish(eq(job), eq(GatedJobState.STARTED), any(), eq(JobGateEventType.GATE_OPENED), any());
    }

    @Test
    void interruptedStartsFailAfterRestartAndAreNotStartedAgain() {
        var job = job(GatedJobType.UPDATE);
        job.setState(GatedJobState.STARTING);
        when(jobs.findByState(GatedJobState.STARTING)).thenReturn(java.util.List.of(job));

        runner.failInterruptedStarts();

        verify(jobGateService).finish(eq(job), eq(GatedJobState.FAILED), any(), eq(JobGateEventType.GATE_FAILED),
                startsWith("Start interrupted"));
        verifyNoInteractions(updateHandler);
    }
}
