package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobLifecycle;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAssignment;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateBypass;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.jwt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class JobGateServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-17T08:00:00Z");

    private JobGateAssignmentJpaRepository assignments;
    private JobGateProfileJpaRepository profiles;
    private GatedServiceJobJpaRepository jobs;
    private JobGateEvaluator evaluator;
    private JobGateEventMessageSender events;
    private final List<JobGateBypass> bypasses = new ArrayList<>();
    private final List<GatedJobLifecycle> lifecycles = new ArrayList<>();
    private JobGateService service;

    private final UUID resourceId = UUID.randomUUID();
    private final UUID instanceId = UUID.randomUUID();
    private JobGateProfile profile;

    @BeforeEach
    void setUp() {
        assignments = mock(JobGateAssignmentJpaRepository.class);
        profiles = mock(JobGateProfileJpaRepository.class);
        jobs = mock(GatedServiceJobJpaRepository.class);
        evaluator = mock(JobGateEvaluator.class);
        events = mock(JobGateEventMessageSender.class);
        when(jobs.save(any())).thenAnswer(i -> {
            GatedServiceJob job = i.getArgument(0);
            if (job.getId() == null) {
                job.setId(UUID.randomUUID());
            }
            return job;
        });
        profile = new JobGateProfile(UUID.randomUUID());
        profile.setTimeoutMinutes(60);
        when(profiles.findById(profile.getId())).thenReturn(Optional.of(profile));
        service = new JobGateService(assignments, profiles, jobs, evaluator, events, bypasses, lifecycles,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void assignWindow() {
        when(assignments.findById(resourceId)).thenReturn(Optional.of(new JobGateAssignment(resourceId, profile.getId())));
    }

    private Optional<GatedServiceJob> gateUpdate() {
        return service.gate(GatedJobType.UPDATE, resourceId, instanceId, null, null, jwt(),
                job -> job.setReason("r"));
    }

    @Test
    void resourceWithoutWindowRunsRightAway() {
        assertThat(gateUpdate()).isEmpty();
        verifyNoInteractions(evaluator, events);
        verify(jobs, never()).save(any());
    }

    @Test
    void openWindowRunsRightAway() {
        assignWindow();
        when(evaluator.evaluate(resourceId, profile)).thenReturn(JobGateEvaluator.Evaluation.open(null));
        assertThat(gateUpdate()).isEmpty();
        verify(jobs, never()).save(any());
    }

    @Test
    void closedWindowStoresWaitingJobAndSendsEvent() {
        assignWindow();
        var next = Instant.parse("2026-12-17T12:00:00Z");
        when(evaluator.evaluate(resourceId, profile)).thenReturn(JobGateEvaluator.Evaluation.closed("closed", next));

        var job = gateUpdate().orElseThrow();

        assertThat(job.getState()).isEqualTo(GatedJobState.WAITING);
        assertThat(job.getType()).isEqualTo(GatedJobType.UPDATE);
        assertThat(job.getServiceInstanceId()).isEqualTo(instanceId);
        assertThat(job.getRequestedBy()).isEqualTo(jwt().getToken().getSubject());
        assertThat(job.getReason()).isEqualTo("r");
        assertThat(job.getDeadline().toInstant()).isEqualTo(NOW.plusSeconds(3600));
        assertThat(job.getNextWindowStart().toInstant()).isEqualTo(next);
        verify(events).send(job, JobGateEventType.GATE_WAITING, "closed");
    }

    @Test
    void systemCallerRecordsTheUserItActsFor() {
        assignWindow();
        when(evaluator.evaluate(resourceId, profile)).thenReturn(JobGateEvaluator.Evaluation.closed("closed", null));
        var crId = UUID.randomUUID();
        var job = service.gate(GatedJobType.UPDATE, resourceId, instanceId, "approver", crId, jwt(), j -> { })
                .orElseThrow();
        assertThat(job.getRequestedBy()).isEqualTo("approver");
        assertThat(job.getChangeRequestId()).isEqualTo(crId);
    }

    @Test
    void bypassSkipsTheWindowWithEvent() {
        assignWindow();
        bypasses.add(request -> "emergency change request");
        assertThat(gateUpdate()).isEmpty();
        verifyNoInteractions(evaluator);
        verify(events).send(any(), eq(JobGateEventType.GATE_BYPASSED), eq("emergency change request"));
    }

    @Test
    void secondUpdateWhileOneWaitsIsRefused() {
        var waiting = waitingJob(GatedJobType.UPDATE);
        when(jobs.findByServiceInstanceIdAndState(instanceId, GatedJobState.WAITING)).thenReturn(List.of(waiting));
        assertThatThrownBy(this::gateUpdate)
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }

    @Test
    void rollbackReplacesTheWaitingUpdate() {
        var waiting = waitingJob(GatedJobType.UPDATE);
        when(jobs.findByServiceInstanceIdAndState(instanceId, GatedJobState.WAITING)).thenReturn(List.of(waiting));

        var result = service.gate(GatedJobType.ROLLBACK, resourceId, instanceId, null, null, jwt(), j -> { });

        assertThat(result).isEmpty();
        assertThat(waiting.getState()).isEqualTo(GatedJobState.CANCELLED);
        assertThat(waiting.getCancelledBy()).isEqualTo("replaced by ROLLBACK");
        verify(events).send(eq(waiting), eq(JobGateEventType.GATE_CANCELLED), any());
    }

    @Test
    void cancelOnlyWaitingJobs() {
        var waiting = waitingJob(GatedJobType.DEPLOY);
        when(jobs.findById(waiting.getId())).thenReturn(Optional.of(waiting));
        assertThat(service.cancel(waiting.getId(), "user").orElseThrow().getState()).isEqualTo(GatedJobState.CANCELLED);
        assertThatThrownBy(() -> service.cancel(waiting.getId(), "user")).isInstanceOf(ResponseStatusException.class);
        assertThat(service.cancel(UUID.randomUUID(), "user")).isEmpty();
    }

    @Test
    void lifecycleIsToldWhenJobEndsWithoutStart() {
        var lifecycle = mock(GatedJobLifecycle.class);
        doThrow(new IllegalStateException("broken")).when(lifecycle).onEndedWithoutStart(any());
        var second = mock(GatedJobLifecycle.class);
        lifecycles.add(lifecycle);
        lifecycles.add(second);
        var job = waitingJob(GatedJobType.UPDATE);

        service.finish(job, GatedJobState.TIMED_OUT, null, JobGateEventType.GATE_TIMEOUT, "late");
        verify(lifecycle).onEndedWithoutStart(job);
        verify(second).onEndedWithoutStart(job);

        var started = waitingJob(GatedJobType.UPDATE);
        service.finish(started, GatedJobState.STARTED, null, JobGateEventType.GATE_OPENED, "ok");
        verify(second, never()).onEndedWithoutStart(started);
    }

    @Test
    void recordBypassOnlyForResourcesWithWindow() {
        service.recordBypass(GatedJobType.ROLLBACK, resourceId, instanceId, "u", null, "automatic rollback");
        verifyNoInteractions(events);
        when(assignments.existsById(resourceId)).thenReturn(true);
        service.recordBypass(GatedJobType.ROLLBACK, resourceId, instanceId, "u", null, "automatic rollback");
        verify(events).send(any(), eq(JobGateEventType.GATE_BYPASSED), eq("automatic rollback"));
    }

    private GatedServiceJob waitingJob(GatedJobType type) {
        var job = new GatedServiceJob(UUID.randomUUID());
        job.setType(type);
        job.setState(GatedJobState.WAITING);
        job.setServiceInstanceId(instanceId);
        job.setResourceId(resourceId);
        job.setRequestedBy("u");
        return job;
    }

    private org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeControlGuard guard() {
        var guard = mock(org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeControlGuard.class);
        service.setChangeControlGuard(guard);
        return guard;
    }

    @Test
    void agentCannotLetAJobWaitNorReplaceWaitingJobs() {
        assignWindow();
        when(evaluator.evaluate(any(), any())).thenReturn(JobGateEvaluator.Evaluation.closed("closed", null));
        var waiting = waitingJob(GatedJobType.UPDATE);
        when(jobs.findByServiceInstanceIdAndState(instanceId, GatedJobState.WAITING)).thenReturn(List.of(waiting));
        doThrow(new org.springframework.security.access.AccessDeniedException("agents propose a change request"))
                .when(guard()).check(any());

        assertThatThrownBy(() -> service.gate(GatedJobType.ROLLBACK, resourceId, instanceId, null, null, jwt(), j -> { }))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);

        assertThat(waiting.getState()).isEqualTo(GatedJobState.WAITING);
        verify(jobs, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void changeControlRefusesAtOnceAlsoWhenTheWindowIsClosed() {
        assignWindow();
        when(evaluator.evaluate(any(), any())).thenReturn(JobGateEvaluator.Evaluation.closed("closed", null));
        var guard = guard();
        doThrow(new org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestRequiredException(
                "needs an approved change request")).when(guard).check(any());

        assertThatThrownBy(this::gateUpdate)
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        verify(jobs, never()).save(any());
        var operation = org.mockito.ArgumentCaptor.forClass(
                org.eclipse.slm.service_management.features.change_requests.api.guard.ServiceOperation.class);
        verify(guard).check(operation.capture());
        assertThat(operation.getValue().action())
                .isEqualTo(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.UPDATE);
        assertThat(operation.getValue().resourceId()).isEqualTo(resourceId);
        assertThat(operation.getValue().serviceInstanceId()).isEqualTo(instanceId);
    }

    @Test
    void bypassReplacesWaitingJobsInsteadOf409() {
        assignWindow();
        bypasses.add(request -> "emergency change request");
        var waiting = waitingJob(GatedJobType.UPDATE);
        when(jobs.findByServiceInstanceIdAndState(instanceId, GatedJobState.WAITING)).thenReturn(List.of(waiting));

        assertThat(gateUpdate()).isEmpty();

        assertThat(waiting.getState()).isEqualTo(GatedJobState.CANCELLED);
        verify(events).send(eq(waiting), eq(JobGateEventType.GATE_CANCELLED), any());
        verify(events).send(any(), eq(JobGateEventType.GATE_BYPASSED), eq("emergency change request"));
    }

    @Test
    void cancelOfAJobThatIsStartingIsAConflict() {
        var waiting = waitingJob(GatedJobType.UPDATE);
        when(jobs.findById(waiting.getId())).thenReturn(Optional.of(waiting));
        doThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException(GatedServiceJob.class, waiting.getId()))
                .when(jobs).save(any());

        assertThatThrownBy(() -> service.cancel(waiting.getId(), "user"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }

    private static org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken admin() {
        var jwt = new org.springframework.security.oauth2.jwt.Jwt("t", NOW, NOW.plusSeconds(60), java.util.Map.of("alg", "none"),
                java.util.Map.of("sub", UUID.randomUUID().toString(), "groups", List.of()));
        return new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(jwt,
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_slm-admin")));
    }

    @Test
    void rollbackOfAnOperatorDoesNotReplaceTheWaitingJobOfAChangeRequest() {
        var waiting = waitingJob(GatedJobType.UPDATE);
        waiting.setChangeRequestId(UUID.randomUUID());
        when(jobs.findByServiceInstanceIdAndState(instanceId, GatedJobState.WAITING)).thenReturn(List.of(waiting));

        assertThatThrownBy(() -> service.gate(GatedJobType.ROLLBACK, resourceId, instanceId, null, null, jwt(), j -> { }))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(waiting.getState()).isEqualTo(GatedJobState.WAITING);

        // an administrator, or a job that is itself part of a change request, replaces it
        assertThat(service.gate(GatedJobType.ROLLBACK, resourceId, instanceId, null, null, admin(), j -> { })).isEmpty();
        assertThat(waiting.getState()).isEqualTo(GatedJobState.CANCELLED);
    }

    @Test
    void replacingAJobThatIsBeingStartedIsAConflict() {
        var waiting = waitingJob(GatedJobType.UPDATE);
        when(jobs.findByServiceInstanceIdAndState(instanceId, GatedJobState.WAITING)).thenReturn(List.of(waiting));
        doThrow(new org.springframework.orm.ObjectOptimisticLockingFailureException(GatedServiceJob.class, waiting.getId()))
                .when(jobs).save(any());

        assertThatThrownBy(() -> service.gate(GatedJobType.UNDEPLOY, resourceId, instanceId, null, null, jwt(), j -> { }))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }
}
