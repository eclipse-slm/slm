package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.common.remote_access.ConnectionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceJobRegistryTest {

    static final int JOB_TIMEOUT_MINUTES = 15;
    static final int STALE_GRACE_MINUTES = 90;
    static final String USER_TOKEN = "user-token-value";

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
    private ServiceJobRegistry registry;
    private AnsibleAction action;
    private UUID ansibleJobId;
    private UUID serviceInstanceId;
    private UUID resourceId;

    static AnsibleJobDTO job(UUID id) {
        return new AnsibleJobDTO(id, "user-1", AnsibleJobStatus.PENDING, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    static AnsibleJobEventMessage event(UUID jobId, AnsibleJobStatus status, String type, UUID instanceId) {
        return new AnsibleJobEventMessage(jobId, status, new JobCorrelation(type, instanceId.toString()), null, null,
                null);
    }

    @BeforeEach
    void setUp() {
        submitter = mock(AnsibleJobSubmitter.class);
        clock = new MutableClock();
        registry = new ServiceJobRegistry(submitter, JOB_TIMEOUT_MINUTES, STALE_GRACE_MINUTES, clock);
        action = new AnsibleAction("https://github.com/eclipse-slm/docker", "main", "undeploy.yml",
                Set.of(ConnectionType.WinSsh, ConnectionType.ssh));
        ansibleJobId = UUID.randomUUID();
        serviceInstanceId = UUID.randomUUID();
        resourceId = UUID.randomUUID();
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(job(ansibleJobId));
    }

    private UndeploymentJobRun submitUndeploy() {
        var run = new UndeploymentJobRun("user-1", serviceInstanceId, resourceId);
        registry.submit(run, USER_TOKEN, action, resourceId, "docker_1", Map.of("service_id", serviceInstanceId.toString()));
        return run;
    }

    @Test
    void submitAddsExtraSecretRefsToActionRefsAndSendsSecretVars() {
        var ref = new org.eclipse.slm.ansible_service.api.model.NamedSecretRef("docker_registry_0", "service-repositories", "vendor_1/2");
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(job(ansibleJobId));
        var run = new UndeploymentJobRun("user-1", serviceInstanceId, resourceId);

        registry.submit(run, USER_TOKEN, action, resourceId, "docker_1", Map.of(), List.of(ref), Map.of("application_url", "u"));

        var actionDto = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        verify(submitter).submit(eq(USER_TOKEN), actionDto.capture(), eq(resourceId), eq("docker_1"), anyMap(),
                eq(Map.of("application_url", "u")), any());
        assertThat(actionDto.getValue().secretRefs()).containsExactly(ref);
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitSendsActionResourceServiceNameCorrelationAndSortedConnectionTypes() {
        var run = submitUndeploy();

        var actionDto = ArgumentCaptor.forClass(AnsibleActionDTO.class);
        ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, String>> secretVars = ArgumentCaptor.forClass(Map.class);
        var correlation = ArgumentCaptor.forClass(JobCorrelation.class);
        verify(submitter).submit(eq(USER_TOKEN), actionDto.capture(), eq(resourceId), eq("docker_1"), vars.capture(),
                secretVars.capture(), correlation.capture());
        assertThat(actionDto.getValue().playbook()).isEqualTo("undeploy.yml");
        assertThat(actionDto.getValue().timeoutMinutes()).isEqualTo(JOB_TIMEOUT_MINUTES);
        assertThat(vars.getValue()).containsEntry("service_id", serviceInstanceId.toString())
                .containsEntry("supported_connection_types", List.of("ssh", "winssh"))
                .doesNotContainKey("keycloak_token");
        assertThat(secretVars.getValue()).isEmpty();
        assertThat(correlation.getValue()).isEqualTo(new JobCorrelation("SERVICE_UNDEPLOY", serviceInstanceId.toString()));
        assertThat(run.getAnsibleJobId()).isEqualTo(ansibleJobId);
        assertThat(run.getSubmittedAt()).isNotNull();
        assertThat(registry.find("SERVICE_UNDEPLOY:" + serviceInstanceId)).containsSame(run);
    }

    @Test
    void secondOperationOfSameTypeForSameInstanceIsRejectedWith409() {
        submitUndeploy();

        assertThatThrownBy(this::submitUndeploy)
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(submitter, times(1)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
    }

    @Test
    void rejectionIsMappedToResponseStatusWithoutCauseAndRemovesTheEntry() {
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(403, AnsibleJobErrorCode.AUTHORIZATION_FAILED));

        assertThatThrownBy(this::submitUndeploy)
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getCause()).isNull();
                });
        assertThat(registry.find("SERVICE_UNDEPLOY:" + serviceInstanceId)).isEmpty();
    }

    @Test
    void rejectionStatusMapping() {
        for (var entry : Map.of(400, HttpStatus.BAD_REQUEST, 404, HttpStatus.NOT_FOUND,
                500, HttpStatus.SERVICE_UNAVAILABLE, 503, HttpStatus.SERVICE_UNAVAILABLE).entrySet()) {
            doThrow(new AnsibleJobRejectedException(entry.getKey(), null))
                    .when(submitter).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
            assertThatThrownBy(this::submitUndeploy)
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(entry.getValue()));
        }
    }

    @Test
    void otherFailureRemovesTheEntryAndPropagates() {
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new IllegalArgumentException("no token"));

        assertThatThrownBy(this::submitUndeploy).isInstanceOf(IllegalArgumentException.class);
        assertThat(registry.find("SERVICE_UNDEPLOY:" + serviceInstanceId)).isEmpty();
    }

    @Test
    void unknownOutcomeKeepsTheEntryIsAcceptedAndNotResubmitted() {
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(0, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));

        var run = submitUndeploy();

        verify(submitter, times(1)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
        assertThat(run.getAnsibleJobId()).isNull();
        assertThat(registry.find("SERVICE_UNDEPLOY:" + serviceInstanceId)).containsSame(run);
        // any job of the correlation completes it
        assertThat(registry.claim(event(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL, "SERVICE_UNDEPLOY",
                serviceInstanceId))).containsSame(run);
    }

    @Test
    void claimReturnsTheRunOnceAndRemovesIt() {
        var run = submitUndeploy();
        var finished = event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_UNDEPLOY", serviceInstanceId);

        assertThat(registry.claim(finished)).containsSame(run);
        assertThat(registry.claim(finished)).isEmpty();
        assertThat(registry.find("SERVICE_UNDEPLOY:" + serviceInstanceId)).isEmpty();
    }

    @Test
    void claimIgnoresEventOfOtherJob() {
        var run = submitUndeploy();

        assertThat(registry.claim(event(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL, "SERVICE_UNDEPLOY",
                serviceInstanceId))).isEmpty();
        assertThat(registry.find("SERVICE_UNDEPLOY:" + serviceInstanceId)).containsSame(run);
    }

    @Test
    void claimIgnoresUnknownCorrelationAndOtherType() {
        submitUndeploy();

        assertThat(registry.claim(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_UNDEPLOY",
                UUID.randomUUID()))).isEmpty();
        assertThat(registry.claim(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_UPDATE",
                serviceInstanceId))).isEmpty();
        assertThat(registry.claim(new AnsibleJobEventMessage(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, null, null,
                null, null))).isEmpty();
        assertThat(registry.find("SERVICE_UNDEPLOY:" + serviceInstanceId)).isPresent();
    }

    @Test
    void submitStoresTheEffectiveTimeoutOnTheRun() {
        var defaultTimeoutRun = submitUndeploy();
        assertThat(defaultTimeoutRun.getTimeoutMinutes()).isEqualTo(JOB_TIMEOUT_MINUTES);
        registry.claim(event(ansibleJobId, AnsibleJobStatus.SUCCESSFUL, "SERVICE_UNDEPLOY", serviceInstanceId));

        action.setTimeoutMinutes(240);
        var longRun = submitUndeploy();
        assertThat(longRun.getTimeoutMinutes()).isEqualTo(240);
    }

    @Test
    void runWithLongActionTimeoutSurvivesTheDefaultCutoff() {
        action.setTimeoutMinutes(240);
        var run = submitUndeploy();

        clock.advance(Duration.ofMinutes(100));
        registry.removeStaleJobs();
        assertThat(registry.find(run.getKey())).containsSame(run);

        // far beyond default timeout + grace (105 min), still within 240 + 90
        clock.advance(Duration.ofMinutes(200));
        registry.removeStaleJobs();
        assertThat(registry.find(run.getKey())).containsSame(run);

        clock.advance(Duration.ofMinutes(30));
        registry.removeStaleJobs();
        assertThat(registry.find(run.getKey())).isEmpty();
    }

    @Test
    void runWithDefaultTimeoutIsDroppedAfterDefaultTimeoutPlusGrace() {
        var run = submitUndeploy();

        clock.advance(Duration.ofMinutes(JOB_TIMEOUT_MINUTES + STALE_GRACE_MINUTES - 1));
        registry.removeStaleJobs();
        assertThat(registry.find(run.getKey())).containsSame(run);

        clock.advance(Duration.ofMinutes(2));
        registry.removeStaleJobs();
        assertThat(registry.find(run.getKey())).isEmpty();
    }

    @Test
    void staleCutoffBoundary() {
        var run = submitUndeploy();
        var cutoff = Duration.ofMinutes(JOB_TIMEOUT_MINUTES + STALE_GRACE_MINUTES);

        clock.advance(cutoff.minusMillis(1));
        registry.removeStaleJobs();
        assertThat(registry.find(run.getKey())).containsSame(run);

        clock.advance(Duration.ofMillis(1));
        registry.removeStaleJobs();
        assertThat(registry.find(run.getKey())).isEmpty();
    }

    @Test
    void staleCleanupKeepsFreshRuns() {
        var run = submitUndeploy();

        registry.removeStaleJobs();

        assertThat(run.getSubmittedAt()).isEqualTo(clock.instant());
        assertThat(registry.find(run.getKey())).containsSame(run);
    }
}
