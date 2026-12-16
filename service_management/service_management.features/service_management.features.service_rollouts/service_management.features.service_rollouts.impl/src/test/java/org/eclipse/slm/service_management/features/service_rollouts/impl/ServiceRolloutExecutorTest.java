package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceHistoryEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

class ServiceRolloutExecutorTest {

    private ServiceRollout tick(RolloutTestFixture f, ServiceRollout rollout) {
        f.executor.process(f.rollout(rollout.getId()));
        return f.rollout(rollout.getId());
    }

    private static List<ServiceRolloutTargetState> states(ServiceRollout rollout) {
        return rollout.getTargets().stream().map(ServiceRolloutTarget::getState).toList();
    }

    @Test
    void startsTargetsUpToMaxParallelAndLinksTheirJobs() throws Exception {
        var f = new RolloutTestFixture(3);
        var rollout = tick(f, f.createUpdate(2, 1));

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.RUNNING);
        assertThat(rollout.getStarted()).isNotNull();
        assertThat(states(rollout)).containsExactly(RUNNING, RUNNING, PENDING);
        assertThat(rollout.getTargets().get(0).getServiceOrderId()).isNotNull();
        assertThat(rollout.getTargets().get(0).getAnsibleJobId()).isNotNull();
        verify(f.serviceInstancesHandler, times(2)).updateServiceInstanceToVersion(any(), eq(f.v2.getId()), any(), any());
    }

    @Test
    void runningTargetsStayRunningAndRolloutCompletesWhenAllSucceeded() throws Exception {
        var f = new RolloutTestFixture(3);
        var rollout = tick(f, f.createUpdate(2, 1));
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(RUNNING, RUNNING, PENDING);

        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(SUCCEEDED, RUNNING, RUNNING);

        f.finishJob(f.instances.get(1).getId(), ServiceOrderResult.SUCCESSFULL);
        f.finishJob(f.instances.get(2).getId(), ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SUCCEEDED, SUCCEEDED, SUCCEEDED);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.COMPLETED);
        assertThat(rollout.getFinished()).isNotNull();
        assertThat(f.credentials.get(rollout.getId())).isEmpty();
    }

    @Test
    void pausesWhenMaxFailuresReachedAndResumeContinuesWithNewBaseline() throws Exception {
        var f = new RolloutTestFixture(3);
        var rollout = tick(f, f.createUpdate(1, 1));
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.FAILED);

        rollout = tick(f, rollout);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(states(rollout)).containsExactly(FAILED, PENDING, PENDING);
        assertThat(rollout.getTargets().get(0).getMessage()).contains("failed");

        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(FAILED, PENDING, PENDING);

        f.handler.resume(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));
        rollout = tick(f, rollout);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.RUNNING);
        assertThat(rollout.getFailureBaseline()).isEqualTo(1);
        assertThat(states(rollout)).containsExactly(FAILED, RUNNING, PENDING);

        f.finishJob(f.instances.get(1).getId(), ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);
        f.finishJob(f.instances.get(2).getId(), ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.FAILED);
        assertThat(states(rollout)).containsExactly(FAILED, SUCCEEDED, SUCCEEDED);
    }

    @Test
    void higherMaxFailuresKeepsGoing() throws Exception {
        var f = new RolloutTestFixture(3);
        var rollout = tick(f, f.createUpdate(1, 2));
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.FAILED);
        rollout = tick(f, rollout);

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.RUNNING);
        assertThat(states(rollout)).containsExactly(FAILED, RUNNING, PENDING);
    }

    @Test
    void pausedRolloutStartsNothingButTracksRunningTargets() throws Exception {
        var f = new RolloutTestFixture(3);
        var rollout = tick(f, f.createUpdate(1, 1));
        f.handler.pause(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);

        rollout = tick(f, rollout);

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(states(rollout)).containsExactly(SUCCEEDED, PENDING, PENDING);
        verify(f.serviceInstancesHandler, times(1)).updateServiceInstanceToVersion(any(), any(), any(), any());
    }

    @Test
    void tokenOfARolloutPausedTooLongIsDroppedAndResumeStoresTheResumersToken() throws Exception {
        var f = new RolloutTestFixture(2);
        var creator = f.jwt(RolloutTestFixture.CREATOR, false, Duration.ofHours(24));
        var request = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        var rollout = tick(f, f.handler.create(request, creator));
        f.handler.pause(rollout.getId(), creator);

        f.clock.advance(RolloutTestFixture.PAUSED_TOKEN_RETENTION.minusMinutes(1));
        rollout = tick(f, rollout);
        assertThat(f.credentials.get(rollout.getId())).isPresent();

        f.clock.advance(Duration.ofMinutes(1));
        rollout = tick(f, rollout);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(f.credentials.get(rollout.getId())).isEmpty();

        var resumeToken = f.jwt(RolloutTestFixture.CREATOR, false);
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);
        var resumed = f.handler.resume(rollout.getId(), resumeToken);
        assertThat(resumed.getPausedAt()).isNull();
        assertThat(f.credentials.get(rollout.getId())).containsSame(resumeToken);
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(SUCCEEDED, RUNNING);
        verify(f.serviceInstancesHandler).updateServiceInstanceToVersion(eq(f.instances.get(1).getId()), any(), any(),
                same(resumeToken));
    }

    @Test
    void tokenIsDroppedWhenTheRolloutIsCancelledOrFails() throws Exception {
        var f = new RolloutTestFixture(2);
        var cancelled = tick(f, f.createUpdate(1, 1));
        f.handler.cancel(cancelled.getId(), f.jwt(RolloutTestFixture.CREATOR, false));
        assertThat(f.credentials.get(cancelled.getId())).isEmpty();

        var g = new RolloutTestFixture(1);
        var failed = tick(g, g.createUpdate(1, 1));
        g.finishJob(g.instances.get(0).getId(), ServiceOrderResult.FAILED);
        failed = tick(g, failed);
        assertThat(failed.getState()).isEqualTo(ServiceRolloutState.FAILED);
        assertThat(g.credentials.get(failed.getId())).isEmpty();
    }

    @Test
    void updatesAreRecordedWithTheRolloutAsReason() throws Exception {
        var f = new RolloutTestFixture(1);
        var request = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        request.setReason("security fix");
        var rollout = tick(f, f.handler.create(request, f.jwt(RolloutTestFixture.CREATOR, false)));

        verify(f.serviceInstancesHandler).updateServiceInstanceToVersion(eq(f.instances.get(0).getId()), eq(f.v2.getId()),
                eq("Rollout " + rollout.getId() + ": security fix"), any());
    }

    private static ServiceRolloutTargetVerification.Result verification(ServiceRolloutTargetVerification.Outcome outcome) {
        return ServiceRolloutTargetVerification.Result.of(outcome);
    }

    @Test
    void targetSucceedsOnlyOnceItsVerificationPassed() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = tick(f, f.createUpdate(1, 1));
        var orderId = rollout.getTargets().get(0).getServiceOrderId();
        f.verifications.put(orderId, verification(ServiceRolloutTargetVerification.Outcome.PENDING));
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);

        f.clock.advance(ServiceRolloutExecutor.LOST_RESULT_TIMEOUT.multipliedBy(3));
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(RUNNING, PENDING); // waits, counts towards maxParallel
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_VERIFICATION_PENDING);

        f.verifications.put(orderId, verification(ServiceRolloutTargetVerification.Outcome.PASSED));
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(SUCCEEDED, RUNNING);
        assertThat(rollout.getTargets().get(0).getMessage()).isNull();
    }

    @Test
    void automaticRollbackByTheVerificationPausesTheRolloutRegardlessOfMaxFailures() throws Exception {
        var f = new RolloutTestFixture(3);
        var rollout = tick(f, f.createUpdate(1, 5));
        f.verifications.put(rollout.getTargets().get(0).getServiceOrderId(),
                new ServiceRolloutTargetVerification.Result(ServiceRolloutTargetVerification.Outcome.ROLLED_BACK, "health check failed"));
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(FAILED, PENDING, PENDING);
        assertThat(rollout.getTargets().get(0).getMessage()).contains("rolled back").contains("health check failed");
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(rollout.getStateMessage()).contains(f.instances.get(0).getId().toString());
    }

    @Test
    void failedVerificationWithoutRollbackCountsAsFailure() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = tick(f, f.createUpdate(1, 5));
        f.verifications.put(rollout.getTargets().get(0).getServiceOrderId(),
                verification(ServiceRolloutTargetVerification.Outcome.FAILED));
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(FAILED, RUNNING);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.RUNNING);
    }

    @Test
    void rollbackToAVersionThatNeverRanIsSkippedAtStart() throws Exception {
        var f = new RolloutTestFixture(1);
        f.instances.get(0).setServiceOfferingVersionId(f.v2.getId());
        var rollout = f.handler.create(f.request(ServiceRolloutMode.ROLLBACK_TO_VERSION, f.v1.getId()),
                f.jwt(RolloutTestFixture.CREATOR, false));
        when(f.serviceInstancesHandler.getHistoryOfServiceInstance(any(), any())).thenReturn(List.of());

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SKIPPED);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutPlanner.MESSAGE_VERSION_NEVER_RAN);
        verify(f.serviceInstancesHandler, never()).rollbackServiceInstance(any(), any(), any(), any());
    }

    @Test
    void cancelSkipsPendingTargetsAndEndsWhenRunningOnesFinished() throws Exception {
        var f = new RolloutTestFixture(3);
        var rollout = tick(f, f.createUpdate(1, 1));

        rollout = f.handler.cancel(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(states(rollout)).containsExactly(RUNNING, SKIPPED, SKIPPED);
        assertThat(rollout.getFinished()).isNull();

        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(SUCCEEDED, SKIPPED, SKIPPED);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(rollout.getFinished()).isNotNull();
        verify(f.serviceInstancesHandler, times(1)).updateServiceInstanceToVersion(any(), any(), any(), any());
    }

    @Test
    void accessIsCheckedAgainBeforeEachStart() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = f.createUpdate(1, 1);
        var lost = f.instances.get(0).getId();
        doThrow(new ServiceInstanceNotFoundException(lost)).when(f.serviceInstancesHandler)
                .getServiceInstanceOfUser(eq(lost), any());

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(FAILED, PENDING);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_NO_ACCESS);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        verify(f.serviceInstancesHandler, never()).updateServiceInstanceToVersion(any(), any(), any(), any());
    }

    @Test
    void runsWithTheCreatorsTokenAndPausesWhenItIsGone() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = tick(f, f.createUpdate(1, 1));
        verify(f.serviceInstancesHandler).updateServiceInstanceToVersion(any(), any(), any(),
                argThat(jwt -> jwt.getToken().getSubject().equals(RolloutTestFixture.CREATOR)));

        f.clock.advance(Duration.ofMinutes(59)); // token expires within the minimum remaining validity
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(rollout.getStateMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_CREDENTIALS_MISSING);
        assertThat(states(rollout)).containsExactly(SUCCEEDED, PENDING);

        f.handler.resume(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(SUCCEEDED, RUNNING);
    }

    @Test
    void conflictingOperationLeavesTargetPending() throws Exception {
        var f = new RolloutTestFixture(1);
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "running")).when(f.serviceInstancesHandler)
                .updateServiceInstanceToVersion(any(), any(), any(), any());

        var rollout = tick(f, f.createUpdate(1, 1));

        assertThat(states(rollout)).containsExactly(PENDING);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.RUNNING);
    }

    @Test
    void rejectedStartFailsTarget() throws Exception {
        var f = new RolloutTestFixture(1);
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "ansible service down")).when(f.serviceInstancesHandler)
                .updateServiceInstanceToVersion(any(), any(), any(), any());

        var rollout = tick(f, f.createUpdate(1, 5));

        assertThat(states(rollout)).containsExactly(FAILED);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo("ansible service down");
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.FAILED);
    }

    @Test
    void targetAlreadyOnVersionIsSkippedAtStart() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = f.createUpdate(2, 1);
        f.instances.get(0).setServiceOfferingVersionId(f.v2.getId());

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SKIPPED, RUNNING);
    }

    @Test
    void orphanClaimIsLinkedToItsRunningJob() throws Exception {
        var f = new RolloutTestFixture(1);
        var rollout = tick(f, f.createUpdate(1, 1));
        var target = rollout.getTargets().get(0);
        var orderId = target.getServiceOrderId();
        target.setServiceOrderId(null); // link lost

        rollout = tick(f, rollout);

        assertThat(rollout.getTargets().get(0).getServiceOrderId()).isEqualTo(orderId);
        assertThat(states(rollout)).containsExactly(RUNNING);
    }

    @Test
    void orphanClaimIsLinkedToItsFinishedOrder() throws Exception {
        var f = new RolloutTestFixture(1);
        var rollout = tick(f, f.createUpdate(1, 1));
        rollout.getTargets().get(0).setServiceOrderId(null);
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SUCCEEDED);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.COMPLETED);
    }

    @Test
    void orphanClaimWithoutJobGoesBackToPendingAfterTimeout() throws Exception {
        var f = new RolloutTestFixture(1);
        var rollout = tick(f, f.createUpdate(1, 1));
        rollout.getTargets().get(0).setServiceOrderId(null);
        f.runs.clear(); // the start never reached the registry (e.g. crash)

        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(RUNNING);

        f.clock.advance(ServiceRolloutExecutor.ORPHAN_CLAIM_TIMEOUT.plusSeconds(1));
        f.executor.syncTarget(rollout, rollout.getTargets().get(0));
        assertThat(states(rollout)).containsExactly(PENDING);
    }

    @Test
    void lostResultFailsTargetAfterTimeout() throws Exception {
        var f = new RolloutTestFixture(1);
        var rollout = tick(f, f.createUpdate(1, 1));
        f.runs.clear(); // dropped as stale, no order saved

        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(RUNNING);

        f.clock.advance(ServiceRolloutExecutor.LOST_RESULT_TIMEOUT.plusSeconds(1));
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(FAILED);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_RESULT_LOST);
    }

    @Test
    void rollbackToPreviousUsesHistoryAndPassesReason() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0);
        instance.setServiceOfferingVersionId(f.v2.getId());
        when(f.serviceInstancesHandler.getHistoryOfServiceInstance(eq(instance.getId()), any())).thenReturn(List.of(
                new ServiceInstanceHistoryEntry(UUID.randomUUID(), new Date(), null, f.v2.getId(), "2.0.0", ServiceOrderResult.SUCCESSFULL,
                        null, null, null, true, false),
                new ServiceInstanceHistoryEntry(UUID.randomUUID(), new Date(), null, f.v1.getId(), "1.0.0", ServiceOrderResult.SUCCESSFULL,
                        null, null, null, false, true)));
        var request = f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null);
        request.setReason("bad model");

        var rollout = f.handler.create(request, f.jwt(RolloutTestFixture.CREATOR, false));
        assertThat(rollout.getTargets().get(0).getToVersion()).isEqualTo("1.0.0");
        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(RUNNING);
        verify(f.serviceInstancesHandler).rollbackServiceInstance(eq(instance.getId()), eq(f.v1.getId()),
                startsWith("Rollout " + rollout.getId() + ": bad model"), any());
    }

    @Test
    void targetChecksCanSkipOrBlockAtStart() throws Exception {
        var f = new RolloutTestFixture(3);
        var rollout = f.createUpdate(3, 5);
        var skipped = f.instances.get(0).getId();
        var blocked = f.instances.get(1).getId();
        f.checks.add((r, t, i) -> {
            if (i.getId().equals(skipped)) return ServiceRolloutTargetCheckResult.skip("not needed");
            if (i.getId().equals(blocked)) return ServiceRolloutTargetCheckResult.block("has dependents");
            return ServiceRolloutTargetCheckResult.allow();
        });

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SKIPPED, FAILED, RUNNING);
        assertThat(rollout.getTargets().get(1).getMessage()).isEqualTo("has dependents");
    }
}
