package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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

    private static final String APPROVER = "approver-uuid";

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
        verify(f.serviceInstancesHandler, times(2)).updateServiceInstanceToVersion(any(), eq(f.v2.getId()), any(), any(), any(), any());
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
        assertThat(f.changeRequests.completions).containsExactly(rollout.getChangeRequestId() + ":true:Rollout "
                + rollout.getId() + " COMPLETED: 3 succeeded, 0 failed, 0 skipped");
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
        verify(f.serviceInstancesHandler, times(1)).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void targetsRunAsSystemInsideTheChangeRequestOnBehalfOfTheApprover() throws Exception {
        var f = new RolloutTestFixture(2);
        f.changeRequests.autoApprove = false;
        var created = f.createUpdate(2, 1);
        var changeRequest = f.changeRequests.only();
        // the creator stays the requester of the change request, the orders run on behalf of the approver
        assertThat(changeRequest.requester().subject()).isEqualTo(RolloutTestFixture.CREATOR);
        f.changeRequests.approve(changeRequest.id(), APPROVER);
        var rollout = tick(f, created);
        assertThat(rollout.getChangeRequestId()).isEqualTo(changeRequest.id());

        verify(f.serviceInstancesHandler, times(2)).updateServiceInstanceToVersion(any(), eq(f.v2.getId()), any(),
                eq(APPROVER), eq(changeRequest.id()), same(f.system));
        assertThat(f.scopes).hasSize(2).allSatisfy(scope -> {
            assertThat(scope).isPresent();
            assertThat(scope.get().changeRequestId()).isEqualTo(changeRequest.id());
            assertThat(scope.get().serviceInstanceIds()).containsExactlyInAnyOrderElementsOf(
                    f.instances.stream().map(i -> i.getId()).toList());
        });
        assertThat(ChangeRequestExecutionScope.current()).isEmpty();
        // the orders record who the rollout runs for and the change request that approved it
        var run = (org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun) f.runs.values().iterator().next();
        assertThat(run.getServiceOrder().getOnBehalfOf()).isEqualTo(APPROVER);
        assertThat(run.getServiceOrder().getChangeRequestId()).isEqualTo(changeRequest.id());
    }

    @Test
    void pausesWhenTheChangeRequestIsNotExecuting() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = f.createUpdate(1, 1);
        f.changeRequests.endWithoutEvent(rollout.getChangeRequestId(), ChangeRequestState.FAILED);

        rollout = tick(f, rollout);

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(rollout.getStateMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_NOT_EXECUTING);
        assertThat(states(rollout)).containsExactly(PENDING, PENDING);
        verify(f.serviceInstancesHandler, never()).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void changeRequestThatFailsWhileExecutingEndsTheRollout() throws Exception {
        var f = new RolloutTestFixture(3);
        var rollout = tick(f, f.createUpdate(1, 1));
        assertThat(states(rollout)).containsExactly(RUNNING, PENDING, PENDING);

        // e.g. the approval expired or was revoked (autonomy switched off) before the next wave
        f.changeRequests.failWhileExecuting(rollout.getChangeRequestId());
        rollout = f.rollout(rollout.getId());

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(rollout.getStateMessage()).startsWith("Change request " + rollout.getChangeRequestId() + " failed");
        assertThat(states(rollout)).containsExactly(RUNNING, SKIPPED, SKIPPED);
        assertThat(rollout.getTargets().get(1).getMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_CHANGE_REQUEST_ENDED);
        assertThat(rollout.getFinished()).isNull();   // the running job is left alone and still tracked

        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(states(rollout)).containsExactly(SUCCEEDED, SKIPPED, SKIPPED);
        assertThat(rollout.getFinished()).isNotNull();
        verify(f.serviceInstancesHandler, times(1)).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    /**
     * The executor saves the end state of the rollout before it completes the change request, whose FAILED / SUCCEEDED
     * event reaches the rollout handler synchronously: the handler then finds an ended rollout and leaves it alone.
     */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = ServiceOrderResult.class, names = {"SUCCESSFULL", "FAILED"})
    void rolloutEndedByTheExecutorKeepsItsStateWhenItsChangeRequestCompletes(ServiceOrderResult result) throws Exception {
        var f = new RolloutTestFixture(1);
        var rollout = tick(f, f.createUpdate(1, 1));
        f.finishJob(f.instances.get(0).getId(), result);

        rollout = tick(f, rollout);

        var succeeded = result == ServiceOrderResult.SUCCESSFULL;
        var ended = succeeded ? ServiceRolloutState.COMPLETED : ServiceRolloutState.FAILED;
        // the end state was saved before the change request was completed (and its event handled)
        assertThat(f.changeRequests.savedStateAtCompletion).containsEntry(rollout.getChangeRequestId(), ended);
        assertThat(f.changeRequests.only().state())
                .isEqualTo(succeeded ? ChangeRequestState.SUCCEEDED : ChangeRequestState.FAILED);
        assertThat(rollout.getState()).isEqualTo(succeeded ? ServiceRolloutState.COMPLETED : ServiceRolloutState.FAILED);
        assertThat(states(rollout)).containsExactly(succeeded ? SUCCEEDED : FAILED);
        if (!succeeded) {
            assertThat(rollout.getStateMessage()).isEqualTo("1 target(s) failed");
        }
    }

    @Test
    void rolloutCancelledByAUserStaysCancelledWhenItsChangeRequestFails() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = f.createUpdate(1, 1);

        rollout = f.handler.cancel(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));

        assertThat(f.changeRequests.savedStateAtCompletion)
                .containsEntry(rollout.getChangeRequestId(), ServiceRolloutState.CANCELLED);
        assertThat(f.changeRequests.only().state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(f.rollout(rollout.getId()).getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(f.rollout(rollout.getId()).getStateMessage()).isEqualTo("Cancelled by user");
        assertThat(states(f.rollout(rollout.getId()))).allMatch(s -> s == SKIPPED);
    }

    @Test
    void changeRequestThatFailsBeforeTheNextStartEndsTheRolloutInsteadOfPausingIt() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = f.createUpdate(1, 1);
        f.changeRequests.failWhileExecuting(rollout.getChangeRequestId());

        rollout = tick(f, rollout);

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(states(rollout)).containsExactly(SKIPPED, SKIPPED);
        assertThat(rollout.getFinished()).isNotNull();
        verify(f.serviceInstancesHandler, never()).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void withoutSystemIdentityNothingStarts() throws Exception {
        var f = new RolloutTestFixture(1);
        var executor = new ServiceRolloutExecutor(f.rolloutRepository, f.planner, f.serviceInstancesHandler,
                f.serviceOfferingHandler, f.serviceJobRegistry, f.orderRepository, ServiceRolloutTargetVerification.NONE,
                f.changeRequests, f.changeRequests, f.gates, null, f.clock);
        var rollout = f.createUpdate(1, 1);

        executor.process(f.rollout(rollout.getId()));

        assertThat(f.rollout(rollout.getId()).getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(f.rollout(rollout.getId()).getStateMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_NO_SYSTEM_IDENTITY);
        verify(f.serviceInstancesHandler, never()).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void failedRolloutAndCancelledRolloutCompleteTheirChangeRequestAsFailed() throws Exception {
        var f = new RolloutTestFixture(1);
        var failed = tick(f, f.createUpdate(1, 1));
        f.finishJob(f.instances.get(0).getId(), ServiceOrderResult.FAILED);
        failed = tick(f, failed);
        assertThat(failed.getState()).isEqualTo(ServiceRolloutState.FAILED);
        assertThat(f.changeRequests.completions).singleElement().asString()
                .startsWith(failed.getChangeRequestId() + ":false:").contains("1 failed");

        var g = new RolloutTestFixture(2);
        var cancelled = g.createUpdate(1, 1);
        g.handler.cancel(cancelled.getId(), g.jwt(RolloutTestFixture.CREATOR, false));
        assertThat(g.changeRequests.completions).singleElement().asString()
                .startsWith(cancelled.getChangeRequestId() + ":false:").contains("CANCELLED");
    }

    @Test
    void updatesAreRecordedWithTheRolloutAsReason() throws Exception {
        var f = new RolloutTestFixture(1);
        var request = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        request.setReason("security fix");
        var rollout = tick(f, f.handler.create(request, f.jwt(RolloutTestFixture.CREATOR, false)));

        verify(f.serviceInstancesHandler).updateServiceInstanceToVersion(eq(f.instances.get(0).getId()), eq(f.v2.getId()),
                eq("Rollout " + rollout.getId() + ": security fix"), any(), any(), any());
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
    void rollbackToAVersionThatNoLongerQualifiesIsSkippedAtStart() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0);
        f.addOrder(instance.getId(), f.v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL);
        instance.setServiceOfferingVersionId(f.v2.getId());
        var rollout = f.handler.create(f.request(ServiceRolloutMode.ROLLBACK_TO_VERSION, f.v1.getId()),
                f.jwt(RolloutTestFixture.CREATOR, false));
        assertThat(states(rollout)).containsExactly(PENDING);
        // the run on v1 failed its post-deployment check meanwhile (e.g. recorded later)
        f.ordersOf(instance.getId()).stream().filter(o -> f.v1.getId().equals(o.getServiceOfferingVersionId()))
                .forEach(o -> o.setVerificationState(
                        org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState.FAILED));

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SKIPPED);
        assertThat(rollout.getTargets().get(0).getMessage()).startsWith(ServiceRolloutPlanner.MESSAGE_ROLLBACK_BLOCKED)
                .contains("failed the post-deployment check");
        verify(f.serviceInstancesHandler, never()).rollbackServiceInstance(any(), any(), any(), any(), any(), any());
    }

    @Test
    void targetWhoseInstanceChangedSinceTheApprovalIsSkipped() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = f.createUpdate(2, 1);
        var v3 = new org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions
                .ServiceOfferingVersion(UUID.randomUUID(), f.offering, "1.5.0",
                new org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container
                        .DockerContainerDeploymentDefinition());
        f.offering.getVersions().add(v3);
        f.instances.get(0).setServiceOfferingVersionId(v3.getId());

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SKIPPED, RUNNING);
        assertThat(rollout.getTargets().get(0).getMessage()).contains("changed since the rollout was approved")
                .contains("1.5.0");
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
        verify(f.serviceInstancesHandler, times(1)).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void removedInstanceFailsItsTarget() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = f.createUpdate(1, 1);
        var removed = f.instances.get(0).getId();
        doThrow(new ServiceInstanceNotFoundException(removed)).when(f.serviceInstancesHandler)
                .getServiceInstanceOfUser(eq(removed), any());

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(FAILED, PENDING);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_NOT_FOUND);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        verify(f.serviceInstancesHandler, never()).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void conflictingOperationLeavesTargetPending() throws Exception {
        var f = new RolloutTestFixture(1);
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "running")).when(f.serviceInstancesHandler)
                .updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());

        var rollout = tick(f, f.createUpdate(1, 1));

        assertThat(states(rollout)).containsExactly(PENDING);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.RUNNING);
    }

    @Test
    void dependencyViolationAtStartFailsTheTargetWithTheReason() throws Exception {
        var f = new RolloutTestFixture(2);
        var violating = f.instances.get(0).getId();
        doThrow(new org.eclipse.slm.service_management.features.service_deployment.impl.dependencies
                .OfferingDependencyViolationException("agent on the resource needs < 2.0.0", List.of()))
                .when(f.serviceInstancesHandler)
                .updateServiceInstanceToVersion(eq(violating), any(), any(), any(), any(), any());
        var rollout = f.createUpdate(2, 5);

        rollout = tick(f, rollout);

        // a 409, but not retried like a conflicting operation: the target fails with the reason
        assertThat(states(rollout)).containsExactly(FAILED, RUNNING);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo("agent on the resource needs < 2.0.0");
    }

    @Test
    void rejectedStartFailsTarget() throws Exception {
        var f = new RolloutTestFixture(1);
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "ansible service down")).when(f.serviceInstancesHandler)
                .updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());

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
    void rollbackToPreviousUsesTheOrdersAndPassesReason() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0);
        f.addOrder(instance.getId(), f.v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL);
        instance.setServiceOfferingVersionId(f.v2.getId());
        var request = f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null);
        request.setReason("bad model");
        f.changeRequests.autoApprove = false;   // rollback to the previous versions needs no approval

        var rollout = f.handler.create(request, f.jwt(RolloutTestFixture.CREATOR, false));
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PENDING);
        assertThat(rollout.getTargets().get(0).getToVersion()).isEqualTo("1.0.0");
        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(RUNNING);
        verify(f.serviceInstancesHandler).rollbackServiceInstance(eq(instance.getId()), eq(f.v1.getId()),
                startsWith("Rollout " + rollout.getId() + ": bad model"), eq(RolloutTestFixture.CREATOR),
                eq(rollout.getChangeRequestId()), same(f.system));
    }


    // --- production windows (gated jobs) ---

    @Test
    void targetWaitingForTheProductionWindowOccupiesASlot() throws Exception {
        var f = new RolloutTestFixture(2);
        f.closedWindows.add(f.instances.get(0).getId());

        var rollout = tick(f, f.createUpdate(1, 1));

        assertThat(states(rollout)).containsExactly(WAITING, PENDING);
        var target = rollout.getTargets().get(0);
        assertThat(target.getGatedJobId()).isEqualTo(f.gatedJobs.keySet().iterator().next());
        assertThat(target.getServiceOrderId()).isNull();
        assertThat(target.getMessage()).startsWith(ServiceRolloutExecutor.MESSAGE_WAITING).contains("next window from");
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(WAITING, PENDING);
        verify(f.serviceInstancesHandler, times(1)).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void waitingTargetIsFollowedWhenTheWindowOpensUntilItSucceeds() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));

        f.openWindow(instance);
        rollout = tick(f, rollout);
        var target = rollout.getTargets().get(0);
        assertThat(states(rollout)).containsExactly(RUNNING);
        assertThat(target.getServiceOrderId()).isEqualTo(f.gatedJobs.values().iterator().next().getServiceOrderId());
        assertThat(target.getMessage()).isNull();

        f.finishJob(instance, ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(SUCCEEDED);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.COMPLETED);
    }

    @ParameterizedTest
    @EnumSource(value = GatedJobState.class, names = {"TIMED_OUT", "CANCELLED", "FAILED"})
    void waitingJobThatEndsWithoutStartFailsItsTargetAndPausesTheRollout(GatedJobState end) throws Exception {
        var f = new RolloutTestFixture(2);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));

        // e.g. an admin replaced the waiting job of the change request with a rollback: it ends CANCELLED
        f.endWaitingJob(instance, end);
        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(FAILED, PENDING);
        assertThat(rollout.getTargets().get(0).getMessage()).contains("production window ended " + end);
        if (end == GatedJobState.CANCELLED) {
            assertThat(rollout.getTargets().get(0).getMessage()).contains("admin-uuid");
        }
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(f.changeRequests.completions).isEmpty();
    }

    @Test
    void noStallDetectionWhileATargetWaits() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));

        f.clock.advance(Duration.ofDays(2));
        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(WAITING);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.RUNNING);
    }

    @Test
    void cancelCancelsWaitingJobsAndEndsTheRollout() throws Exception {
        var f = new RolloutTestFixture(3);
        f.closedWindows.add(f.instances.get(0).getId());
        var rollout = tick(f, f.createUpdate(2, 1));
        assertThat(states(rollout)).containsExactly(WAITING, RUNNING, PENDING);

        rollout = f.handler.cancel(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));

        assertThat(states(rollout)).containsExactly(SKIPPED, RUNNING, SKIPPED);
        var job = f.gatedJobs.values().iterator().next();
        assertThat(job.getState()).isEqualTo(GatedJobState.CANCELLED);
        assertThat(job.getCancelledBy()).isEqualTo("rollout " + rollout.getId());
        assertThat(rollout.getFinished()).isNull();

        f.finishJob(f.instances.get(1).getId(), ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(SKIPPED, SUCCEEDED, SKIPPED);
        assertThat(rollout.getFinished()).isNotNull();
    }

    @Test
    void cancelFollowsAWaitingJobThatIsAlreadyStartingUntilItEnds() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));
        var job = f.gatedJobs.values().iterator().next();
        job.setState(GatedJobState.STARTING); // the runner is starting it: cancel gives 409

        rollout = f.handler.cancel(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));
        assertThat(states(rollout)).containsExactly(WAITING);
        assertThat(rollout.getFinished()).isNull();
        when(f.rolloutRepository.findByStateWithTargetInState(ServiceRolloutState.CANCELLED, WAITING))
                .thenReturn(List.of(rollout));

        job.setState(GatedJobState.WAITING);
        f.openWindow(instance);
        f.executor.tick();
        assertThat(states(rollout)).containsExactly(RUNNING);

        f.finishJob(instance, ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(SUCCEEDED);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(rollout.getFinished()).isNotNull();
    }

    @Test
    void changeRequestThatFailsCancelsTheWaitingJobs() throws Exception {
        var f = new RolloutTestFixture(1);
        f.closedWindows.add(f.instances.get(0).getId());
        var rollout = tick(f, f.createUpdate(1, 1));

        f.changeRequests.failWhileExecuting(rollout.getChangeRequestId());

        rollout = f.rollout(rollout.getId());
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(states(rollout)).containsExactly(SKIPPED);
        assertThat(f.gatedJobs.values().iterator().next().getState()).isEqualTo(GatedJobState.CANCELLED);
        assertThat(rollout.getFinished()).isNotNull();
    }

    @Test
    void crashRecoveryAdoptsTheWaitingJobOfTheChangeRequest() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));
        // the job was gated, but the target was stored as claimed only (crash before saving the waiting state)
        var target = rollout.getTargets().get(0);
        var jobId = target.getGatedJobId();
        target.setState(RUNNING);
        target.setGatedJobId(null);

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(WAITING);
        assertThat(rollout.getTargets().get(0).getGatedJobId()).isEqualTo(jobId);
        f.clock.advance(ServiceRolloutExecutor.ORPHAN_CLAIM_TIMEOUT.plusSeconds(1));
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(WAITING);
        verify(f.serviceInstancesHandler, times(1)).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void waitingJobOfAnotherChangeRequestIsNotAdopted() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));
        var target = rollout.getTargets().get(0);
        var foreign = target.getGatedJobId();
        f.gatedJobs.get(foreign).setChangeRequestId(UUID.randomUUID());
        f.closedWindows.remove(instance);
        target.setState(RUNNING);
        target.setGatedJobId(null);
        f.clock.advance(ServiceRolloutExecutor.ORPHAN_CLAIM_TIMEOUT.plusSeconds(1));

        // not adopted: the claim goes back to pending after the timeout
        f.executor.syncTarget(rollout, rollout.getTargets().get(0));

        assertThat(rollout.getTargets().get(0).getGatedJobId()).isNull();
        assertThat(states(rollout)).containsExactly(PENDING);
    }

    @Test
    void waitingJobThatVanishedFailsItsTarget() throws Exception {
        var f = new RolloutTestFixture(1);
        f.closedWindows.add(f.instances.get(0).getId());
        var rollout = tick(f, f.createUpdate(1, 5));
        f.gatedJobs.clear();

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(FAILED);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_GATED_JOB_NOT_FOUND);
    }

    @Test
    void refusedStartAfterTheRolloutEndedIsNotATargetFailure() throws Exception {
        var f = new RolloutTestFixture(2);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 5));
        var job = f.gatedJobs.values().iterator().next();
        job.setState(GatedJobState.STARTING); // the window opened, the runner is starting the job

        // kill switch / expiry: the change request fails, the rollout is cancelled before the job starts ...
        f.changeRequests.failWhileExecuting(rollout.getChangeRequestId());
        rollout = f.rollout(rollout.getId());
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(states(rollout)).containsExactly(WAITING, SKIPPED);

        // ... and the gate then refuses the start
        job.setState(GatedJobState.FAILED);
        job.setFailure("change request no longer executes");
        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SKIPPED, SKIPPED);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_CANCELLED);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(rollout.getFinished()).isNotNull();
        verify(f.serviceInstancesHandler, times(1)).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void refusedStartOfAChangeRequestThatNoLongerExecutesIsNotATargetFailure() throws Exception {
        var f = new RolloutTestFixture(2);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));
        f.changeRequests.endWithoutEvent(rollout.getChangeRequestId(), ChangeRequestState.FAILED);
        f.endWaitingJob(instance, GatedJobState.FAILED);

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SKIPPED, PENDING);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_CHANGE_REQUEST_ENDED);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(rollout.getStateMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_NOT_EXECUTING);
        verify(f.serviceInstancesHandler, times(1)).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void cancelByAUserAfterTheChangeRequestFailedStillCancelsWaitingJobs() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));
        f.changeRequests.endWithoutEvent(rollout.getChangeRequestId(), ChangeRequestState.FAILED);

        rollout = f.handler.cancel(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));

        assertThat(states(rollout)).containsExactly(SKIPPED);
        assertThat(f.gatedJobs.values().iterator().next().getState()).isEqualTo(GatedJobState.CANCELLED);
        assertThat(rollout.getFinished()).isNotNull();
    }

    @Test
    void pauseCancelsWaitingJobsAndTheirTargetsArePendingAgain() throws Exception {
        var f = new RolloutTestFixture(3);
        var a = f.instances.get(0).getId();
        f.closedWindows.add(f.instances.get(1).getId());
        f.closedWindows.add(f.instances.get(2).getId());
        var rollout = tick(f, f.createUpdate(3, 5));
        assertThat(states(rollout)).containsExactly(RUNNING, WAITING, WAITING);

        f.verifications.put(rollout.getTargets().get(0).getServiceOrderId(),
                new ServiceRolloutTargetVerification.Result(ServiceRolloutTargetVerification.Outcome.ROLLED_BACK, "health"));
        f.finishJob(a, ServiceOrderResult.SUCCESSFULL);
        rollout = tick(f, rollout);

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(states(rollout)).containsExactly(FAILED, PENDING, PENDING);
        assertThat(rollout.getTargets().get(1).getGatedJobId()).isNull();
        var by = "rollout " + rollout.getId();
        assertThat(f.gatedJobs.values()).allSatisfy(job -> {
            assertThat(job.getState()).isEqualTo(GatedJobState.CANCELLED);
            assertThat(job.getCancelledBy()).isEqualTo(by);
        });

        // the windows open: nothing starts while paused
        f.closedWindows.clear();
        var paused = tick(f, rollout);
        assertThat(states(paused)).containsExactly(FAILED, PENDING, PENDING);
        verify(f.serviceInstancesHandler, times(3)).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());

        // resume starts them again on the normal path
        f.handler.resume(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));
        var resumed = tick(f, paused);
        assertThat(states(resumed)).containsExactly(FAILED, RUNNING, RUNNING);
    }

    @Test
    void pauseFollowsAWaitingJobThatIsAlreadyStarting() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));
        var job = f.gatedJobs.values().iterator().next();
        job.setState(GatedJobState.STARTING);
        f.handler.pause(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));

        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(WAITING);

        job.setState(GatedJobState.WAITING);
        f.openWindow(instance);
        rollout = tick(f, rollout);
        assertThat(states(rollout)).containsExactly(RUNNING);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
    }

    @Test
    void jobCancelledByTheRolloutItselfIsNotATargetFailure() throws Exception {
        var f = new RolloutTestFixture(2);
        var instance = f.instances.get(0).getId();
        f.closedWindows.add(instance);
        var rollout = tick(f, f.createUpdate(1, 1));
        var target = rollout.getTargets().get(0);
        var first = target.getGatedJobId();
        // the rollout cancelled the job (pause), but saving the pending target failed: it is still WAITING
        f.jobGateService.cancel(first, "rollout " + rollout.getId());
        assertThat(states(rollout)).containsExactly(WAITING, PENDING);

        rollout = tick(f, rollout);

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.RUNNING);
        // pending again and started anew (the window is still closed: a new waiting job)
        assertThat(states(rollout)).containsExactly(WAITING, PENDING);
        assertThat(rollout.getTargets().get(0).getGatedJobId()).isNotEqualTo(first);
        assertThat(f.changeRequests.completions).isEmpty();
    }

    @Test
    void jobCancelledByTheRolloutItselfSkipsTheTargetOfACancelledRollout() throws Exception {
        var f = new RolloutTestFixture(1);
        f.closedWindows.add(f.instances.get(0).getId());
        var rollout = tick(f, f.createUpdate(1, 1));
        f.jobGateService.cancel(rollout.getTargets().get(0).getGatedJobId(), "rollout " + rollout.getId());
        rollout.setState(ServiceRolloutState.CANCELLED); // saving the skipped target failed

        rollout = tick(f, rollout);

        assertThat(states(rollout)).containsExactly(SKIPPED);
        assertThat(rollout.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutExecutor.MESSAGE_CANCELLED);
        assertThat(rollout.getFinished()).isNotNull();
    }

    @Test
    void otherErrorsOfTheCancelAreNotSwallowedByTheExecutor() throws Exception {
        var f = new RolloutTestFixture(1);
        f.closedWindows.add(f.instances.get(0).getId());
        var rollout = tick(f, f.createUpdate(1, 1));
        when(f.jobGateService.cancel(any(), any())).thenThrow(new IllegalStateException("db down"));
        f.handler.pause(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));

        var paused = f.rollout(rollout.getId());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> f.executor.process(paused))
                .isInstanceOf(IllegalStateException.class);
        assertThat(states(paused)).containsExactly(WAITING);
    }

    @Test
    void pauseByAUserReleasesWaitingJobsRightAway() throws Exception {
        var f = new RolloutTestFixture(3);
        f.closedWindows.add(f.instances.get(1).getId());
        f.closedWindows.add(f.instances.get(2).getId());
        var rollout = tick(f, f.createUpdate(3, 1));
        assertThat(states(rollout)).containsExactly(RUNNING, WAITING, WAITING);
        var jobs = List.copyOf(f.gatedJobs.values());
        jobs.get(1).setState(GatedJobState.STARTING); // being started: followed, not released

        rollout = f.handler.pause(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(states(rollout)).containsExactly(RUNNING, PENDING, WAITING);
        assertThat(jobs.get(0).getState()).isEqualTo(GatedJobState.CANCELLED);
        assertThat(rollout.getTargets().get(1).getGatedJobId()).isNull();
    }

    @Test
    void pauseByAUserOnlyLogsErrorsOfTheCancel() throws Exception {
        var f = new RolloutTestFixture(1);
        f.closedWindows.add(f.instances.get(0).getId());
        var rollout = tick(f, f.createUpdate(1, 1));
        when(f.jobGateService.cancel(any(), any())).thenThrow(new IllegalStateException("db down"));

        rollout = f.handler.pause(rollout.getId(), f.jwt(RolloutTestFixture.CREATOR, false));

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PAUSED);
        assertThat(states(rollout)).containsExactly(WAITING);
    }
}
