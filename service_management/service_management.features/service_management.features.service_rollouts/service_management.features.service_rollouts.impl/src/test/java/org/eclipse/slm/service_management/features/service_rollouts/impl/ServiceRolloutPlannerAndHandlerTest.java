package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutNotFoundException;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolation;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolationReason;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState.PENDING;
import static org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState.SKIPPED;
import static org.eclipse.slm.service_management.features.service_rollouts.impl.RolloutTestFixture.CREATOR;
import static org.eclipse.slm.service_management.features.service_rollouts.impl.RolloutTestFixture.OTHER_USER;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ServiceRolloutPlannerAndHandlerTest {

    @Test
    void previewSelectsAllInstancesOfTheOfferingAndSkipsThoseOnTheTargetVersion() throws Exception {
        var f = new RolloutTestFixture(3);
        f.instances.get(2).setServiceOfferingVersionId(f.v2.getId());
        f.instances.add(new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new ArrayList<>(), new ArrayList<>()));

        var preview = f.handler.preview(f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId()), f.jwt(CREATOR, false));

        assertThat(preview.getAllInstances()).isTrue();
        assertThat(preview.getTargets()).extracting(ServiceRolloutTarget::getState).containsExactly(PENDING, PENDING, SKIPPED);
        assertThat(preview.getTargets().get(0).getFromVersion()).isEqualTo("1.0.0");
        assertThat(preview.getTargets().get(0).getToVersion()).isEqualTo("2.0.0");
        assertThat(preview.getTargets().get(2).getMessage()).isEqualTo(ServiceRolloutPlanner.MESSAGE_ALREADY_ON_VERSION);
        assertThat(preview.getMaxParallel()).isEqualTo(1);
        assertThat(preview.getMaxFailures()).isEqualTo(1);
        assertThat(preview.getCreatedBy()).isEqualTo(CREATOR);
        verify(f.rolloutRepository, never()).save(any());
    }

    @Test
    void currentVersionFilterAndExplicitSelection() throws Exception {
        var f = new RolloutTestFixture(3);
        f.instances.get(1).setServiceOfferingVersionId(f.v2.getId());
        var request = f.request(ServiceRolloutMode.ROLLBACK_TO_VERSION, f.v1.getId());
        request.setCurrentServiceOfferingVersionId(f.v2.getId());

        var all = f.handler.preview(request, f.jwt(CREATOR, false));
        assertThat(all.getTargets()).extracting(ServiceRolloutTarget::getServiceInstanceId)
                .containsExactly(f.instances.get(1).getId());

        request.setCurrentServiceOfferingVersionId(null);
        request.setServiceInstanceIds(List.of(f.instances.get(2).getId(), f.instances.get(1).getId()));
        var explicit = f.handler.preview(request, f.jwt(CREATOR, false));
        assertThat(explicit.getAllInstances()).isFalse();
        assertThat(explicit.getTargets()).extracting(ServiceRolloutTarget::getServiceInstanceId)
                .containsExactly(f.instances.get(2).getId(), f.instances.get(1).getId());
        assertThat(explicit.getTargets()).extracting(ServiceRolloutTarget::getState).containsExactly(SKIPPED, PENDING);
    }

    @Test
    void targetWhoseTargetVersionLacksADependencyIsSkippedWithEnforce() throws Exception {
        var f = new RolloutTestFixture(2);
        var violating = f.instances.get(1);
        when(f.dependencyChecker.check(eq(f.v2), eq(violating.getResourceId()), any())).thenReturn(List.of(
                new OfferingDependencyViolation(f.v2.getId(), null, OfferingDependencyViolationReason.MISSING,
                        List.of(), "model server missing")));

        var preview = f.handler.preview(f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId()), f.jwt(CREATOR, false));

        assertThat(preview.getTargets()).extracting(ServiceRolloutTarget::getState).containsExactly(PENDING, SKIPPED);
        assertThat(preview.getTargets().get(1).getMessage())
                .isEqualTo(ServiceRolloutPlanner.MESSAGE_DEPENDENCIES_VIOLATED + "model server missing");
        // the reverse check sees only the change of the target that stays planned
        verify(f.dependencyChecker).checkDependentsAfter(eq(f.offering.getId()),
                eq(java.util.Map.of(f.instances.get(0).getId(), f.v2)), any());
    }

    @Test
    void instancesInOtherActiveRolloutsAreSkipped() throws Exception {
        var f = new RolloutTestFixture(2);
        when(f.rolloutRepository.findServiceInstanceIdsOfTargets(any(), any()))
                .thenReturn(List.of(f.instances.get(0).getId()));

        var preview = f.handler.preview(f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId()), f.jwt(CREATOR, false));

        assertThat(preview.getTargets()).extracting(ServiceRolloutTarget::getState).containsExactly(SKIPPED, PENDING);
        assertThat(preview.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutPlanner.MESSAGE_IN_OTHER_ROLLOUT);
    }

    @Test
    void rollbackToPreviousWithoutHistorySkipsTarget() throws Exception {
        var f = new RolloutTestFixture(1);   // only deployed, never updated

        var preview = f.handler.preview(f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null), f.jwt(CREATOR, false));

        assertThat(preview.getTargets().get(0).getState()).isEqualTo(SKIPPED);
        assertThat(preview.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutPlanner.MESSAGE_NO_PREVIOUS_VERSION);
        assertThatThrownBy(() -> f.handler.create(f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null), f.jwt(CREATOR, false)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("No service instance to change");
    }

    @Test
    void rollbackToVersionOnlyToVersionsThatRanOnTheInstance() throws Exception {
        var f = new RolloutTestFixture(3);
        f.instances.forEach(i -> i.setServiceOfferingVersionId(f.v2.getId()));
        var failedOnV1 = f.instances.get(1).getId();
        var neverOnV1 = f.instances.get(2).getId();
        f.ordersOf(failedOnV1).forEach(o -> o.setServiceOrderResult(ServiceOrderResult.FAILED));
        f.ordersOf(neverOnV1).forEach(o -> o.setServiceOfferingVersionId(f.v2.getId()));
        f.instances.forEach(i -> f.addOrder(i.getId(), f.v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL));

        var preview = f.handler.preview(f.request(ServiceRolloutMode.ROLLBACK_TO_VERSION, f.v1.getId()), f.jwt(CREATOR, false));

        assertThat(preview.getTargets()).extracting(ServiceRolloutTarget::getState).containsExactly(PENDING, SKIPPED, SKIPPED);
        assertThat(preview.getTargets().get(1).getMessage()).startsWith(ServiceRolloutPlanner.MESSAGE_ROLLBACK_BLOCKED)
                .contains("never ran");
        assertThat(preview.getTargets().get(2).getMessage()).startsWith(ServiceRolloutPlanner.MESSAGE_ROLLBACK_BLOCKED);
    }

    @Test
    void rollbackToVersionWhoseContentChangedIsSkipped() throws Exception {
        var f = new RolloutTestFixture(1);
        var instance = f.instances.get(0);
        f.ordersOf(instance.getId()).forEach(o -> o.setContentHash("sha256:other"));
        f.addOrder(instance.getId(), f.v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL);
        instance.setServiceOfferingVersionId(f.v2.getId());

        var preview = f.handler.preview(f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null), f.jwt(CREATOR, false));

        assertThat(preview.getTargets().get(0).getState()).isEqualTo(SKIPPED);
        assertThat(preview.getTargets().get(0).getMessage()).contains("has changed since");
    }

    @Test
    void agentsMayOnlyRollBackToThePreviousVersionOnFewTargets() throws Exception {
        var f = new RolloutTestFixture(RolloutTestFixture.AGENT_MAX_TARGETS + 1);
        var agent = f.agentJwt("agent-uuid");

        assertThat(status(() -> f.handler.create(f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId()), agent))).isEqualTo(403);
        assertThat(status(() -> f.handler.preview(f.request(ServiceRolloutMode.ROLLBACK_TO_VERSION, f.v1.getId()), agent))).isEqualTo(403);

        var all = f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null);
        assertThat(status(() -> f.handler.preview(all, agent))).isEqualTo(400);

        var explicit = f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null);
        explicit.setServiceInstanceIds(f.instances.stream().map(ServiceInstance::getId).toList());
        assertThat(status(() -> f.handler.preview(explicit, agent))).isEqualTo(400);

        explicit.setServiceInstanceIds(f.instances.subList(0, RolloutTestFixture.AGENT_MAX_TARGETS).stream()
                .map(ServiceInstance::getId).toList());
        assertThat(f.handler.preview(explicit, agent).getTargets()).hasSize(RolloutTestFixture.AGENT_MAX_TARGETS);

        // the same selection is fine for a user without the role
        assertThat(f.handler.preview(f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId()), f.jwt(CREATOR, false))
                .getTargets()).hasSize(RolloutTestFixture.AGENT_MAX_TARGETS + 1);
    }

    @Test
    void invalidRequestsAreRejected() throws Exception {
        var f = new RolloutTestFixture(1);
        var jwt = f.jwt(CREATOR, false);

        assertThat(status(() -> f.handler.preview(f.request(ServiceRolloutMode.UPDATE_TO_VERSION, null), jwt))).isEqualTo(400);
        assertThat(status(() -> f.handler.preview(f.request(ServiceRolloutMode.UPDATE_TO_VERSION, UUID.randomUUID()), jwt))).isEqualTo(400);
        var badParallel = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        badParallel.setMaxParallel(0);
        assertThat(status(() -> f.handler.preview(badParallel, jwt))).isEqualTo(400);

        var otherOffering = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), f.v1.getId(), new ArrayList<>(), new ArrayList<>());
        f.instances.add(otherOffering);
        var foreign = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        foreign.setServiceInstanceIds(List.of(otherOffering.getId()));
        assertThat(status(() -> f.handler.preview(foreign, jwt))).isEqualTo(400);

        var noAccess = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        var hidden = UUID.randomUUID();
        noAccess.setServiceInstanceIds(List.of(hidden));
        doThrow(new ServiceInstanceNotFoundException(hidden)).when(f.serviceInstancesHandler)
                .getServiceInstanceOfUser(eq(hidden), any(), eq(org.eclipse.slm.common.access.AccessMode.EXECUTE));
        assertThat(status(() -> f.handler.preview(noAccess, jwt))).isEqualTo(404);
    }

    @Test
    void createProposesOneChangeRequestForTheWholeRollout() throws Exception {
        var f = new RolloutTestFixture(2);
        f.changeRequests.autoApprove = false;
        var request = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        request.setReason("security fix");

        var rollout = f.handler.create(request, f.jwt(CREATOR, false));

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PENDING_APPROVAL);
        assertThat(f.rollout(rollout.getId())).isSameAs(rollout);
        var changeRequest = f.changeRequests.only();
        assertThat(rollout.getChangeRequestId()).isEqualTo(changeRequest.id());
        assertThat(changeRequest.action()).isEqualTo(ChangeRequestAction.ROLLOUT);
        assertThat(changeRequest.targetRef()).isEqualTo(rollout.getId().toString());
        assertThat(changeRequest.title()).isEqualTo("Rollout of Offering: update to version 2.0.0 (2 service instances)");
        assertThat(changeRequest.description()).startsWith("security fix");
        assertThat(changeRequest.toVersionId()).isEqualTo(f.v2.getId());
        assertThat(changeRequest.affectedServiceInstanceIds()).containsExactlyElementsOf(
                f.instances.stream().map(ServiceInstance::getId).toList());
        assertThat(changeRequest.affectedResourceIds()).containsExactlyElementsOf(
                f.instances.stream().map(ServiceInstance::getResourceId).toList());
        assertThat(changeRequest.contentHash()).startsWith("sha256:");

        // waiting for approval: the executor does not touch it
        f.executor.tick();
        assertThat(f.rollout(rollout.getId()).getState()).isEqualTo(ServiceRolloutState.PENDING_APPROVAL);
        verify(f.serviceInstancesHandler, never()).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());

        f.changeRequests.approve(changeRequest.id(), "approver-uuid");
        assertThat(f.rollout(rollout.getId()).getState()).isEqualTo(ServiceRolloutState.PENDING);
        assertThat(f.changeRequests.only().state()).isEqualTo(ChangeRequestState.EXECUTING);
    }

    @Test
    void approvalIsBoundToThePlan() throws Exception {
        var f = new RolloutTestFixture(2);
        f.changeRequests.autoApprove = false;
        var rollout = f.createUpdate(1, 1);
        var hash = f.changeRequests.only().contentHash();

        rollout.setMaxParallel(2);
        assertThat(f.actionHandler.contentHash(f.changeRequests.only())).isNotEqualTo(hash);
        rollout.setMaxParallel(1);
        assertThat(f.actionHandler.contentHash(f.changeRequests.only())).isEqualTo(hash);
        rollout.getTargets().get(1).setState(SKIPPED);
        assertThat(f.actionHandler.contentHash(f.changeRequests.only())).isNotEqualTo(hash);

        // executing with a changed plan fails the change request, which fails the rollout
        f.changeRequests.approve(rollout.getChangeRequestId(), "approver-uuid");
        assertThat(f.changeRequests.only().state()).isEqualTo(ChangeRequestState.FAILED);
        assertThat(f.rollout(rollout.getId()).getState()).isEqualTo(ServiceRolloutState.FAILED);
        assertThat(f.rollout(rollout.getId()).getTargets()).extracting(ServiceRolloutTarget::getState)
                .containsOnly(SKIPPED);
    }

    @Test
    void rejectedChangeRequestCancelsTheRolloutAndCancelWithdrawsIt() throws Exception {
        var f = new RolloutTestFixture(2);
        f.changeRequests.autoApprove = false;
        var rejected = f.createUpdate(1, 1);
        f.changeRequests.reject(rejected.getChangeRequestId());
        assertThat(f.rollout(rejected.getId()).getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(f.rollout(rejected.getId()).getStateMessage()).contains("rejected");
        assertThat(f.rollout(rejected.getId()).getFinished()).isNotNull();

        var g = new RolloutTestFixture(1);
        g.changeRequests.autoApprove = false;
        var cancelled = g.createUpdate(1, 1);
        assertThat(status(() -> g.handler.pause(cancelled.getId(), g.jwt(CREATOR, false)))).isEqualTo(409);
        g.handler.cancel(cancelled.getId(), g.jwt(CREATOR, false));
        assertThat(g.changeRequests.only().state()).isEqualTo(ChangeRequestState.WITHDRAWN);
        assertThat(g.rollout(cancelled.getId()).getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(g.changeRequests.completions).isEmpty();
    }

    @Test
    void rolloutIsNotKeptIfItsChangeRequestIsRefused() throws Exception {
        var f = new RolloutTestFixture(1);
        var proposals = mock(org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestProposals.class);
        when(proposals.propose(any(), any())).thenThrow(new ResponseStatusException(
                org.springframework.http.HttpStatus.FORBIDDEN, "risk class closed to agents"));
        var handler = new ServiceRolloutHandler(f.rolloutRepository, f.planner, proposals, f.changeRequests,
                f.serviceInstancesHandler, f.gates, RolloutTestFixture.MAX_PAGE_SIZE, f.clock);

        assertThat(status(() -> handler.create(f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId()),
                f.jwt(CREATOR, false)))).isEqualTo(403);
        assertThat(f.rollouts).isEmpty();
    }

    @Test
    void onlyTheCreatorCanProposeARolloutOnce() throws Exception {
        var f = new RolloutTestFixture(1);
        f.changeRequests.autoApprove = false;
        var rollout = f.createUpdate(1, 1);
        var request = new org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest(
                "again", null, ChangeRequestAction.ROLLOUT, null, null, rollout.getId().toString(), null, null, null,
                null, null, null, null, null, null, null, null, null, null);

        assertThat(status(() -> f.actionHandler.resolve(request, f.jwt(CREATOR, false)))).isEqualTo(409);
        rollout.setChangeRequestId(null);
        assertThatThrownBy(() -> f.actionHandler.resolve(request, f.jwt(OTHER_USER, true)))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(f.actionHandler.resolve(request, f.jwt(CREATOR, false)).targetRef())
                .isEqualTo(rollout.getId().toString());
    }

    /**
     * A rollout change request has no single target, but names its offering and all its targets: autonomy policies
     * scoped by the offering evaluate it by the offering and check every affected target.
     */
    @Test
    void rolloutChangeRequestNamesItsOfferingAndAllTargetsButNoSingleTarget() throws Exception {
        var f = new RolloutTestFixture(3);
        f.changeRequests.autoApprove = false;
        var rollout = f.createUpdate(1, 1);
        rollout.setChangeRequestId(null);
        var request = new org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest(
                "rollout", null, ChangeRequestAction.ROLLOUT, null, null, rollout.getId().toString(), null, null, null,
                null, null, null, null, null, null, null, null, null, null);

        var target = f.actionHandler.resolve(request, f.jwt(CREATOR, false));

        assertThat(target.targetResourceId()).isNull();
        assertThat(target.targetServiceInstanceId()).isNull();
        assertThat(target.serviceOfferingId()).isNotNull().isEqualTo(rollout.getServiceOfferingId());
        assertThat(target.affectedServiceInstanceIds()).containsExactlyInAnyOrderElementsOf(
                f.instances.stream().map(i -> i.getId()).toList());
        assertThat(target.affectedResourceIds()).containsExactlyInAnyOrderElementsOf(
                f.instances.stream().map(i -> i.getResourceId()).distinct().toList());
    }

    /** Rollbacks name every planned target with the version it goes back to (the rule is applied per target). */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(ServiceRolloutMode.class)
    void rollbacksNameEveryTargetForTheRollbackRule(ServiceRolloutMode mode) throws Exception {
        var f = new RolloutTestFixture(2);
        f.changeRequests.autoApprove = false;
        f.instances.forEach(i -> {
            f.addOrder(i.getId(), f.v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL);
            i.setServiceOfferingVersionId(f.v2.getId());
        });
        if (mode == ServiceRolloutMode.UPDATE_TO_VERSION) {
            f.instances.forEach(i -> i.setServiceOfferingVersionId(f.v1.getId()));
        }
        var target = switch (mode) {
            case UPDATE_TO_VERSION -> f.v2.getId();
            case ROLLBACK_TO_VERSION -> f.v1.getId();
            case ROLLBACK_TO_PREVIOUS -> null;
        };

        var rollout = f.handler.create(f.request(mode, target), f.jwt(CREATOR, false));

        var rollbackTargets = f.actionHandler.rollbackTargets(f.changeRequests.only());
        if (mode == ServiceRolloutMode.UPDATE_TO_VERSION) {
            assertThat(rollbackTargets).isEmpty();
            assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PENDING_APPROVAL);
        } else {
            // also for ROLLBACK_TO_PREVIOUS: the directly previous version of each instance, resolved at planning
            assertThat(rollbackTargets).containsExactlyElementsOf(f.instances.stream()
                    .map(i -> new org.eclipse.slm.service_management.features.change_requests.api.spi
                            .ChangeRequestActionHandler.RollbackTarget(i.getId(), rollout.getServiceOfferingId(), f.v1.getId()))
                    .toList());
            assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PENDING);
        }

        // per target as a single change: UPDATE to the target version, or ROLLBACK (also to a named version)
        var perTarget = f.actionHandler.perTargetChanges(f.changeRequests.only()).orElseThrow();
        var update = mode == ServiceRolloutMode.UPDATE_TO_VERSION;
        assertThat(perTarget.action()).isEqualTo(update ? ChangeRequestAction.UPDATE : ChangeRequestAction.ROLLBACK);
        assertThat(perTarget.targets()).containsExactlyElementsOf(f.instances.stream()
                .map(i -> new org.eclipse.slm.service_management.features.change_requests.api.spi
                        .ChangeRequestActionHandler.TargetChange(i.getId(), i.getResourceId(),
                        rollout.getServiceOfferingId(), update ? f.v1.getId() : f.v2.getId(),
                        update ? f.v2.getId() : f.v1.getId()))
                .toList());
    }

    @Test
    void theNotionOfAgentOfTheChangeManagementApplies() throws Exception {
        var f = new RolloutTestFixture(1);
        var device = f.jwt("device-uuid", false);
        f.planner.setAgentRecognizer(auth -> auth == device);

        assertThat(status(() -> f.handler.create(f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId()), device)))
                .isEqualTo(403);
    }

    @Test
    void agentRollbackToPreviousNeedsNoApprovalWithinItsLimits() throws Exception {
        var f = new RolloutTestFixture(RolloutTestFixture.AGENT_MAX_TARGETS);
        f.changeRequests.autoApprove = false;
        f.instances.forEach(i -> {
            f.addOrder(i.getId(), f.v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL);
            i.setServiceOfferingVersionId(f.v2.getId());
        });
        var agent = f.agentJwt("agent-uuid");

        var rollout = f.handler.create(f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null), agent);

        assertThat(f.actionHandler.rollbackTargets(f.changeRequests.only())).hasSize(RolloutTestFixture.AGENT_MAX_TARGETS);
        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PENDING);
        assertThat(f.changeRequests.only().requester().subject()).isEqualTo(agent.getToken().getSubject());

        // more targets than agents may change: refused when the change request is resolved
        rollout.setState(ServiceRolloutState.PENDING_APPROVAL);
        rollout.setChangeRequestId(null);
        var extra = new org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget();
        extra.setServiceInstanceId(UUID.randomUUID());
        rollout.getTargets().add(extra);
        var request = new org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestCreateRequest(
                "again", null, ChangeRequestAction.ROLLOUT, null, null, rollout.getId().toString(), null, null, null,
                null, null, null, null, null, null, null, null, null, null);
        assertThat(status(() -> f.actionHandler.resolve(request, agent))).isEqualTo(400);
    }

    @Test
    void rolloutsAreVisibleToCreatorAndAdminsInFull() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = f.createUpdate(1, 1);
        assertThat(rollout.getCanControl()).isTrue();
        assertThat(rollout.getCanResume()).isTrue();

        var admin = f.handler.get(rollout.getId(), f.jwt(OTHER_USER, true));
        assertThat(admin.getTargets()).hasSize(2);
        assertThat(admin.getCanControl()).isTrue();
        assertThat(admin.getCanResume()).isTrue();

        var page = PageRequest.of(0, 20);
        when(f.rolloutRepository.findAllOfOffering(any(), any())).thenReturn(new PageImpl<>(List.of(rollout), page, 1));
        var adminList = f.handler.list(null, 0, 20, f.jwt(OTHER_USER, true));
        assertThat(adminList.getItems()).containsExactly(rollout);
        assertThat(adminList.getTotalElements()).isEqualTo(1);
        verify(f.rolloutRepository).findAllOfOffering(isNull(), argThat(p -> p.getPageNumber() == 0 && p.getPageSize() == 20
                && p.getSort().getOrderFor("created").isDescending()));
        verify(f.rolloutRepository, never()).findVisible(any(), any(), any(), any());
    }

    @Test
    void usersWithAccessToSomeTargetsSeeOnlyThoseTargetsAndCannotControl() throws Exception {
        var f = new RolloutTestFixture(2);
        var rollout = f.createUpdate(1, 1);
        var visible = f.instances.get(1);
        when(f.serviceInstancesHandler.getServiceInstancesOfUser(argThat(jwt -> jwt != null
                && OTHER_USER.equals(jwt.getToken().getSubject())))).thenReturn(List.of(visible));

        var view = f.handler.get(rollout.getId(), f.jwt(OTHER_USER, false));
        assertThat(view).isNotSameAs(rollout);
        assertThat(view.getId()).isEqualTo(rollout.getId());
        assertThat(view.getTargets()).extracting(ServiceRolloutTarget::getServiceInstanceId).containsExactly(visible.getId());
        assertThat(view.getHiddenTargets()).isEqualTo(1);
        assertThat(view.getCanControl()).isFalse();
        assertThat(f.rollout(rollout.getId()).getTargets()).hasSize(2);

        assertThat(status(() -> f.handler.pause(rollout.getId(), f.jwt(OTHER_USER, false)))).isEqualTo(403);
        assertThat(status(() -> f.handler.cancel(rollout.getId(), f.jwt(OTHER_USER, false)))).isEqualTo(403);
        assertThat(status(() -> f.handler.resume(rollout.getId(), f.jwt(OTHER_USER, false)))).isEqualTo(403);
        assertThat(f.rollout(rollout.getId()).getState()).isEqualTo(ServiceRolloutState.PENDING);

        when(f.rolloutRepository.findVisible(any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(rollout), PageRequest.of(0, 10), 1));
        var list = f.handler.list(f.offering.getId(), 0, 10, f.jwt(OTHER_USER, false));
        assertThat(list.getItems()).hasSize(1);
        assertThat(list.getItems().get(0).getTargets()).hasSize(1);
        assertThat(list.getItems().get(0).getHiddenTargets()).isEqualTo(1);
        verify(f.rolloutRepository).findVisible(eq(f.offering.getId()), eq(OTHER_USER), eq(java.util.Set.of(visible.getId())), any());
    }

    @Test
    void usersWithoutAccessToAnyTargetDoNotSeeTheRollout() throws Exception {
        var f = new RolloutTestFixture(1);
        var rollout = f.createUpdate(1, 1);
        when(f.serviceInstancesHandler.getServiceInstancesOfUser(argThat(jwt -> jwt != null
                && OTHER_USER.equals(jwt.getToken().getSubject())))).thenReturn(List.of());

        assertThatThrownBy(() -> f.handler.get(rollout.getId(), f.jwt(OTHER_USER, false)))
                .isInstanceOf(ServiceRolloutNotFoundException.class);
        assertThatThrownBy(() -> f.handler.cancel(rollout.getId(), f.jwt(OTHER_USER, false)))
                .isInstanceOf(ServiceRolloutNotFoundException.class);

        when(f.rolloutRepository.findVisible(any(), any(), any(), any())).thenReturn(Page.empty());
        f.handler.list(null, 0, 10, f.jwt(OTHER_USER, false));
        // no accessible instance: a placeholder id instead of an empty "in ()"
        verify(f.rolloutRepository).findVisible(isNull(), eq(OTHER_USER), argThat(ids -> ids.size() == 1), any());
    }

    @Test
    void limitsAreEnforced() throws Exception {
        var f = new RolloutTestFixture(RolloutTestFixture.MAX_TARGETS + 1);
        var jwt = f.jwt(CREATOR, false);

        var tooParallel = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        tooParallel.setMaxParallel(RolloutTestFixture.MAX_PARALLEL + 1);
        assertThat(status(() -> f.handler.preview(tooParallel, jwt))).isEqualTo(400);

        var allInstances = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        assertThat(status(() -> f.handler.create(allInstances, jwt))).isEqualTo(400);

        var explicit = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        explicit.setServiceInstanceIds(f.instances.stream().map(ServiceInstance::getId).toList());
        assertThat(status(() -> f.handler.preview(explicit, jwt))).isEqualTo(400);
        verify(f.serviceInstancesHandler, never()).getServiceInstanceOfUser(any(), any(), any());

        explicit.setServiceInstanceIds(f.instances.subList(0, RolloutTestFixture.MAX_TARGETS).stream()
                .map(ServiceInstance::getId).toList());
        assertThat(f.handler.preview(explicit, jwt).getTargets()).hasSize(RolloutTestFixture.MAX_TARGETS);

        assertThat(status(() -> f.handler.list(null, 0, RolloutTestFixture.MAX_PAGE_SIZE + 1, jwt))).isEqualTo(400);
        assertThat(status(() -> f.handler.list(null, -1, 10, jwt))).isEqualTo(400);
        assertThat(status(() -> f.handler.list(null, 0, 0, jwt))).isEqualTo(400);
    }

    @Test
    void creatorAndAdminsCanResumeOnlyPausedRollouts() throws Exception {
        var f = new RolloutTestFixture(1);
        var rollout = f.createUpdate(1, 1);
        var admin = f.jwt(OTHER_USER, true);

        assertThat(status(() -> f.handler.resume(rollout.getId(), f.jwt(CREATOR, false)))).isEqualTo(409);
        f.handler.pause(rollout.getId(), admin);
        var resumed = f.handler.resume(rollout.getId(), admin);
        assertThat(resumed.getState()).isEqualTo(ServiceRolloutState.PENDING);
        f.handler.pause(rollout.getId(), admin);
        assertThat(f.handler.resume(rollout.getId(), f.jwt(CREATOR, false)).getState())
                .isEqualTo(ServiceRolloutState.PENDING);

        var cancelled = f.handler.cancel(rollout.getId(), admin);
        assertThat(cancelled.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(cancelled.getFinished()).isNotNull();
        assertThat(status(() -> f.handler.pause(rollout.getId(), admin))).isEqualTo(409);
    }

    private static int status(ThrowingRunnable runnable) {
        try {
            runnable.run();
        } catch (ResponseStatusException e) {
            return e.getStatusCode().value();
        } catch (Exception e) {
            throw new AssertionError("Unexpected exception " + e, e);
        }
        throw new AssertionError("No exception");
    }

    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws Exception;
    }
}
