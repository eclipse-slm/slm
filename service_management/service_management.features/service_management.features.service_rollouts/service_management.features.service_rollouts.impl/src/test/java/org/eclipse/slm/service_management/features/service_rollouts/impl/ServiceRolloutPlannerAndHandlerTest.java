package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutNotFoundException;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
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
        var f = new RolloutTestFixture(1);
        when(f.serviceInstancesHandler.getHistoryOfServiceInstance(any(), any())).thenReturn(List.of());

        var preview = f.handler.preview(f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null), f.jwt(CREATOR, false));

        assertThat(preview.getTargets().get(0).getState()).isEqualTo(SKIPPED);
        assertThat(preview.getTargets().get(0).getMessage()).isEqualTo(ServiceRolloutPlanner.MESSAGE_NO_PREVIOUS_VERSION);
        assertThatThrownBy(() -> f.handler.create(f.request(ServiceRolloutMode.ROLLBACK_TO_PREVIOUS, null), f.jwt(CREATOR, false)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("No service instance to change");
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
                .getServiceInstanceOfUser(eq(hidden), any());
        assertThat(status(() -> f.handler.preview(noAccess, jwt))).isEqualTo(404);
    }

    @Test
    void createStoresRolloutAndCreatorToken() throws Exception {
        var f = new RolloutTestFixture(2);

        var rollout = f.createUpdate(2, 1);

        assertThat(rollout.getState()).isEqualTo(ServiceRolloutState.PENDING);
        assertThat(f.rollout(rollout.getId())).isSameAs(rollout);
        assertThat(f.credentials.get(rollout.getId())).get()
                .extracting(jwt -> jwt.getToken().getSubject()).isEqualTo(CREATOR);
    }

    @Test
    void rolloutsAreVisibleToCreatorAndAdminsOnly() throws Exception {
        var f = new RolloutTestFixture(1);
        var rollout = f.createUpdate(1, 1);

        assertThat(f.handler.get(rollout.getId(), f.jwt(CREATOR, false))).isSameAs(rollout);
        assertThat(f.handler.get(rollout.getId(), f.jwt(OTHER_USER, true))).isSameAs(rollout);
        assertThatThrownBy(() -> f.handler.get(rollout.getId(), f.jwt(OTHER_USER, false)))
                .isInstanceOf(ServiceRolloutNotFoundException.class);
        assertThatThrownBy(() -> f.handler.cancel(rollout.getId(), f.jwt(OTHER_USER, false)))
                .isInstanceOf(ServiceRolloutNotFoundException.class);

        when(f.rolloutRepository.findByCreatedByOrderByCreatedDesc(CREATOR)).thenReturn(List.of(rollout));
        when(f.rolloutRepository.findAllByOrderByCreatedDesc()).thenReturn(List.of(rollout));
        assertThat(f.handler.list(null, f.jwt(CREATOR, false))).containsExactly(rollout);
        assertThat(f.handler.list(UUID.randomUUID(), f.jwt(OTHER_USER, true))).isEmpty();
        verify(f.rolloutRepository, never()).findByCreatedByOrderByCreatedDesc(OTHER_USER);
    }

    @Test
    void onlyTheCreatorCanResumeAndOnlyPausedRollouts() throws Exception {
        var f = new RolloutTestFixture(1);
        var rollout = f.createUpdate(1, 1);
        var admin = f.jwt(OTHER_USER, true);

        assertThat(status(() -> f.handler.resume(rollout.getId(), f.jwt(CREATOR, false)))).isEqualTo(409);
        f.handler.pause(rollout.getId(), admin);
        assertThat(status(() -> f.handler.resume(rollout.getId(), admin))).isEqualTo(403);

        var resumed = f.handler.resume(rollout.getId(), f.jwt(CREATOR, false));
        assertThat(resumed.getState()).isEqualTo(ServiceRolloutState.PENDING);

        var cancelled = f.handler.cancel(rollout.getId(), admin);
        assertThat(cancelled.getState()).isEqualTo(ServiceRolloutState.CANCELLED);
        assertThat(cancelled.getFinished()).isNotNull();
        assertThat(f.credentials.get(rollout.getId())).isEmpty();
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
