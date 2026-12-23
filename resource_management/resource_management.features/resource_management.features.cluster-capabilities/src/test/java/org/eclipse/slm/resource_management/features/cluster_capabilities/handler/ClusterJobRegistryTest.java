package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClusterJobRegistryTest {

    /** Clock whose time the test moves forward. */
    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-10-20T08:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private AnsibleJobSubmitter submitter;
    private MutableClock clock;
    private ClusterJobRegistry registry;
    private ClusterCapabilityService service;
    private AnsibleAction installAction;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() {
        submitter = mock(AnsibleJobSubmitter.class);
        clock = new MutableClock();
        registry = new ClusterJobRegistry(submitter, ClusterTestData.JOB_TIMEOUT_MINUTES,
                ClusterTestData.STALE_GRACE_MINUTES, clock);
        var capability = ClusterTestData.capability();
        service = ClusterTestData.clusterService(capability);
        installAction = (AnsibleAction) capability.getActions().get(ActionType.INSTALL);
        ansibleJobId = UUID.randomUUID();
        when(submitter.submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any()))
                .thenReturn(ClusterTestData.job(ansibleJobId));
    }

    private ClusterJob createJob() {
        return new ClusterJob(ClusterJob.CORRELATION_TYPE_CREATE, service, ClusterTestData.USER_UUID);
    }

    private ClusterJob submitCreateJob() {
        var job = createJob();
        registry.submit(job, ClusterTestData.jwt(), installAction, null, new HashMap<>(Map.of("resource_id", service.getServiceId().toString())), null);
        return job;
    }

    @Test
    void operationIsUnfinishedUntilItsResultWasTakenOver() {
        var id = service.getServiceId().toString();
        submitCreateJob();
        assertThat(registry.isUnfinished(id, ClusterJob.CORRELATION_TYPE_CREATE)).isTrue();
        assertThat(registry.isUnfinished(id, ClusterJob.CORRELATION_TYPE_SCALE)).isFalse();

        var event = mock(org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage.class);
        when(event.getJobId()).thenReturn(ansibleJobId);
        when(event.getCorrelation()).thenReturn(new JobCorrelation(ClusterJob.CORRELATION_TYPE_CREATE, id));
        var claimed = registry.claim(event).orElseThrow();
        assertThat(registry.isRunning(id, ClusterJob.CORRELATION_TYPE_CREATE)).isFalse();
        assertThat(registry.isUnfinished(id, ClusterJob.CORRELATION_TYPE_CREATE)).isTrue();

        registry.completed(claimed);
        assertThat(registry.isUnfinished(id, ClusterJob.CORRELATION_TYPE_CREATE)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitSendsActionWithDefaultTimeoutCorrelationAndSortedConnectionTypes() {
        var job = submitCreateJob();

        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, String>> secretVars = ArgumentCaptor.forClass(Map.class);
        var correlation = ArgumentCaptor.forClass(JobCorrelation.class);
        verify(submitter).submitToTargets(eq(ClusterTestData.USER_TOKEN), action.capture(), eq(null), eq(null), vars.capture(),
                secretVars.capture(), correlation.capture(), eq(null));
        assertThat(action.getValue().playbook()).isEqualTo("install.yml");
        assertThat(action.getValue().timeoutMinutes()).isEqualTo(ClusterTestData.JOB_TIMEOUT_MINUTES);
        assertThat(vars.getValue()).containsEntry("resource_id", service.getServiceId().toString())
                .containsEntry("supported_connection_types", List.of("ssh", "winssh"));
        assertThat(secretVars.getValue()).isEmpty();
        assertThat(correlation.getValue()).isEqualTo(new JobCorrelation("CLUSTER_CREATE", service.getServiceId().toString()));
        assertThat(job.getAnsibleJobId()).isEqualTo(ansibleJobId);
        assertThat(job.getSubmittedAt()).isNotNull();
        assertThat(registry.find("CLUSTER_CREATE:" + service.getServiceId().toString())).containsSame(job);
    }

    @Test
    void rejectionIsMappedToResponseStatusAndRemovesTheEntry() {
        when(submitter.submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any()))
                .thenThrow(new AnsibleJobRejectedException(403, AnsibleJobErrorCode.AUTHORIZATION_FAILED));

        assertThatThrownBy(this::submitCreateJob)
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCause()).isNull();
                });
        assertThat(registry.find("CLUSTER_CREATE:" + service.getServiceId().toString())).isEmpty();
    }

    @Test
    void unavailableServiceIsAnsweredWith503() {
        when(submitter.submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any()))
                .thenThrow(new AnsibleJobRejectedException(500, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE));

        assertThatThrownBy(this::submitCreateJob)
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void unknownOutcomeKeepsTheEntryAndIsNotResubmitted() {
        when(submitter.submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any()))
                .thenThrow(new AnsibleJobRejectedException(0, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));

        var job = submitCreateJob();

        verify(submitter, times(1)).submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any());
        assertThat(job.getAnsibleJobId()).isNull();
        assertThat(registry.find("CLUSTER_CREATE:" + service.getServiceId().toString())).containsSame(job);
    }

    @Test
    void secondOperationOfTheSameTypeOnTheSameClusterIsRejectedWithConflict() {
        submitCreateJob();

        assertThatThrownBy(this::submitCreateJob)
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(submitter, times(1)).submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any());
    }

    @Test
    void claimReturnsTheJobOnceAndRemovesIt() {
        var job = submitCreateJob();
        var event = ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", service, null);

        assertThat(registry.claim(event)).containsSame(job);
        assertThat(registry.claim(event)).isEmpty();
        assertThat(registry.find("CLUSTER_CREATE:" + service.getServiceId().toString())).isEmpty();
    }

    @Test
    void claimIgnoresEventsOfAnotherAnsibleJobAndKeepsTheEntry() {
        var job = submitCreateJob();
        var event = ClusterTestData.event(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", service, null);

        assertThat(registry.claim(event)).isEmpty();
        assertThat(registry.find("CLUSTER_CREATE:" + service.getServiceId().toString())).containsSame(job);
    }

    @Test
    void claimAcceptsAnyJobIdWhileTheAnsibleJobIdIsUnknown() {
        when(submitter.submitToTargets(anyString(), any(), any(), any(), anyMap(), anyMap(), any(), any()))
                .thenThrow(new AnsibleJobRejectedException(0, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));
        var job = submitCreateJob();
        var event = ClusterTestData.event(UUID.randomUUID(), AnsibleJobStatus.FAILED, "CLUSTER_CREATE", service, null);

        assertThat(registry.claim(event)).containsSame(job);
    }

    @Test
    void claimIgnoresUnknownKeys() {
        submitCreateJob();
        var otherType = ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_DELETE", service, null);

        assertThat(registry.claim(otherType)).isEmpty();
        assertThat(registry.find("CLUSTER_CREATE:" + service.getServiceId().toString())).isPresent();
    }

    @Test
    void submitStoresTheEffectiveTimeoutOnTheJob() {
        var defaultTimeoutJob = submitCreateJob();
        assertThat(defaultTimeoutJob.getTimeoutMinutes()).isEqualTo(ClusterTestData.JOB_TIMEOUT_MINUTES);

        installAction.setTimeoutMinutes(240);
        var deleteJob = new ClusterJob(ClusterJob.CORRELATION_TYPE_DELETE, service, ClusterTestData.USER_UUID);
        registry.submit(deleteJob, ClusterTestData.jwt(), installAction, null, Map.of(), null);
        assertThat(deleteJob.getTimeoutMinutes()).isEqualTo(240);
    }

    @Test
    void entryWithLongActionTimeoutSurvivesTheDefaultCutoff() {
        installAction.setTimeoutMinutes(240);
        var job = submitCreateJob();

        clock.advance(Duration.ofMinutes(100));
        registry.removeStaleClusterJobs();
        assertThat(registry.find(job.getKey())).containsSame(job);

        // far beyond default timeout + grace (105 min), still within 240 + 90
        clock.advance(Duration.ofMinutes(200));
        registry.removeStaleClusterJobs();
        assertThat(registry.find(job.getKey())).containsSame(job);

        clock.advance(Duration.ofMinutes(30));
        registry.removeStaleClusterJobs();
        assertThat(registry.find(job.getKey())).isEmpty();
    }

    @Test
    void entryWithDefaultTimeoutIsDroppedAfterDefaultTimeoutPlusGrace() {
        var job = submitCreateJob();

        clock.advance(Duration.ofMinutes(ClusterTestData.JOB_TIMEOUT_MINUTES + ClusterTestData.STALE_GRACE_MINUTES - 1));
        registry.removeStaleClusterJobs();
        assertThat(registry.find(job.getKey())).containsSame(job);

        clock.advance(Duration.ofMinutes(2));
        assertThat(registry.removeStaleClusterJobs()).containsExactly(job);
        assertThat(registry.find(job.getKey())).isEmpty();
        assertThat(registry.removeStaleClusterJobs()).isEmpty();
    }

    @Test
    void staleCutoffBoundary() {
        var job = submitCreateJob();
        var cutoff = Duration.ofMinutes(ClusterTestData.JOB_TIMEOUT_MINUTES + ClusterTestData.STALE_GRACE_MINUTES);

        clock.advance(cutoff.minusMillis(1));
        registry.removeStaleClusterJobs();
        assertThat(registry.find(job.getKey())).containsSame(job);

        clock.advance(Duration.ofMillis(1));
        registry.removeStaleClusterJobs();
        assertThat(registry.find(job.getKey())).isEmpty();
    }

    @Test
    void submittedAtComesFromTheClock() {
        var job = submitCreateJob();

        assertThat(job.getSubmittedAt()).isEqualTo(clock.instant());
    }

    @Test
    void staleCheckOnEmptyRegistryDoesNothing() {
        registry.removeStaleClusterJobs();
        verifyNoInteractions(submitter);
    }
}
