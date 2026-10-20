package org.eclipse.slm.resource_management.features.capabilities.clusters.handler;

import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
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

    private AnsibleJobSubmitter submitter;
    private ClusterJobRegistry registry;
    private MultiHostCapabilityService service;
    private AnsibleAction installAction;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() {
        submitter = mock(AnsibleJobSubmitter.class);
        registry = new ClusterJobRegistry(submitter, ClusterTestData.JOB_TIMEOUT_MINUTES);
        var capability = ClusterTestData.capability();
        service = ClusterTestData.clusterService(capability);
        installAction = (AnsibleAction) capability.getActions().get(ActionType.INSTALL);
        ansibleJobId = UUID.randomUUID();
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenReturn(ClusterTestData.job(ansibleJobId));
    }

    private ClusterJob createJob() {
        return new ClusterJob(ClusterJob.CORRELATION_TYPE_CREATE, service, ClusterTestData.USER_UUID);
    }

    private ClusterJob submitCreateJob() {
        var job = createJob();
        registry.submit(job, ClusterTestData.USER_TOKEN, installAction, null, new HashMap<>(Map.of("resource_id", service.getId())));
        return job;
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitSendsActionWithDefaultTimeoutCorrelationAndSortedConnectionTypes() {
        var job = submitCreateJob();

        var action = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, String>> secretVars = ArgumentCaptor.forClass(Map.class);
        var correlation = ArgumentCaptor.forClass(JobCorrelation.class);
        verify(submitter).submit(eq(ClusterTestData.USER_TOKEN), action.capture(), eq(null), eq(null), vars.capture(),
                secretVars.capture(), correlation.capture());
        assertThat(action.getValue().playbook()).isEqualTo("install.yml");
        assertThat(action.getValue().timeoutMinutes()).isEqualTo(ClusterTestData.JOB_TIMEOUT_MINUTES);
        assertThat(vars.getValue()).containsEntry("resource_id", service.getId())
                .containsEntry("supported_connection_types", List.of("ssh", "winssh"));
        assertThat(secretVars.getValue()).isEmpty();
        assertThat(correlation.getValue()).isEqualTo(new JobCorrelation("CLUSTER_CREATE", service.getId()));
        assertThat(job.getAnsibleJobId()).isEqualTo(ansibleJobId);
        assertThat(job.getSubmittedAt()).isNotNull();
        assertThat(registry.find("CLUSTER_CREATE:" + service.getId())).containsSame(job);
    }

    @Test
    void rejectionIsMappedToResponseStatusAndRemovesTheEntry() {
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(403, AnsibleJobErrorCode.AUTHORIZATION_FAILED));

        assertThatThrownBy(this::submitCreateJob)
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCause()).isNull();
                });
        assertThat(registry.find("CLUSTER_CREATE:" + service.getId())).isEmpty();
    }

    @Test
    void unavailableServiceIsAnsweredWith503() {
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(500, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE));

        assertThatThrownBy(this::submitCreateJob)
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void unknownOutcomeKeepsTheEntryAndIsNotResubmitted() {
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(0, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));

        var job = submitCreateJob();

        verify(submitter, times(1)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
        assertThat(job.getAnsibleJobId()).isNull();
        assertThat(registry.find("CLUSTER_CREATE:" + service.getId())).containsSame(job);
    }

    @Test
    void secondOperationOfTheSameTypeOnTheSameClusterIsRejectedWithConflict() {
        submitCreateJob();

        assertThatThrownBy(this::submitCreateJob)
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(submitter, times(1)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
    }

    @Test
    void claimReturnsTheJobOnceAndRemovesIt() {
        var job = submitCreateJob();
        var event = ClusterTestData.event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", service, null);

        assertThat(registry.claim(event)).containsSame(job);
        assertThat(registry.claim(event)).isEmpty();
        assertThat(registry.find("CLUSTER_CREATE:" + service.getId())).isEmpty();
    }

    @Test
    void claimIgnoresEventsOfAnotherAnsibleJobAndKeepsTheEntry() {
        var job = submitCreateJob();
        var event = ClusterTestData.event(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL, "CLUSTER_CREATE", service, null);

        assertThat(registry.claim(event)).isEmpty();
        assertThat(registry.find("CLUSTER_CREATE:" + service.getId())).containsSame(job);
    }

    @Test
    void claimAcceptsAnyJobIdWhileTheAnsibleJobIdIsUnknown() {
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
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
        assertThat(registry.find("CLUSTER_CREATE:" + service.getId())).isPresent();
    }

    @Test
    void staleEntriesAreRemovedAfterJobTimeoutPlusGracePeriod() {
        var job = submitCreateJob();
        var submittedAt = job.getSubmittedAt();

        registry.removeStaleClusterJobs(submittedAt.plus(Duration.ofMinutes(ClusterTestData.JOB_TIMEOUT_MINUTES + 4)));
        assertThat(registry.find("CLUSTER_CREATE:" + service.getId())).isPresent();

        registry.removeStaleClusterJobs(submittedAt.plus(Duration.ofMinutes(ClusterTestData.JOB_TIMEOUT_MINUTES + 6)));
        assertThat(registry.find("CLUSTER_CREATE:" + service.getId())).isEmpty();
    }

    @Test
    void staleCheckOnEmptyRegistryDoesNothing() {
        registry.removeStaleClusterJobs(Instant.now());
        verifyNoInteractions(submitter);
    }
}
