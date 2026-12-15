package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Entity mapping and queries of the rollouts against MariaDB (Testcontainers). */
@DataJpaTest
@ContextConfiguration(classes = { ServiceRolloutJpaRepositoryIT.TestConfig.class })
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ServiceRolloutJpaRepositoryIT {

    @Configuration
    @EntityScan(basePackageClasses = ServiceRollout.class)
    @EnableJpaRepositories(basePackageClasses = ServiceRolloutJpaRepository.class)
    static class TestConfig {
    }

    @Autowired
    private ServiceRolloutJpaRepository repository;

    private ServiceRollout rollout(ServiceRolloutState state, String createdBy, UUID... instanceIds) {
        var rollout = new ServiceRollout();
        rollout.setServiceOfferingId(UUID.randomUUID());
        rollout.setMode(ServiceRolloutMode.UPDATE_TO_VERSION);
        rollout.setTargetServiceOfferingVersionId(UUID.randomUUID());
        rollout.setState(state);
        rollout.setCreatedBy(createdBy);
        rollout.setReason("bad version");
        var position = 0;
        for (var id : instanceIds) {
            var target = new ServiceRolloutTarget();
            target.setPosition(position++);
            target.setServiceInstanceId(id);
            target.setFromVersion("1.0.0");
            target.setToVersion("2.0.0");
            rollout.getTargets().add(target);
        }
        return repository.saveAndFlush(rollout);
    }

    @Test
    void savesRolloutWithOrderedTargets() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var saved = rollout(ServiceRolloutState.RUNNING, "u1", a, b);

        var found = repository.findById(saved.getId()).orElseThrow();
        assertThat(found.getTargets()).extracting(ServiceRolloutTarget::getServiceInstanceId).containsExactly(a, b);
        assertThat(found.getReason()).isEqualTo("bad version");
        assertThat(found.getTargets().get(0).getState()).isEqualTo(ServiceRolloutTargetState.PENDING);
    }

    @Test
    void queriesForExecutorAndPlanner() {
        var busy = UUID.randomUUID();
        var running = rollout(ServiceRolloutState.RUNNING, "u1", busy);
        var cancelled = rollout(ServiceRolloutState.CANCELLED, "u2", UUID.randomUUID());
        cancelled.getTargets().get(0).setState(ServiceRolloutTargetState.RUNNING);
        cancelled = repository.saveAndFlush(cancelled);
        rollout(ServiceRolloutState.COMPLETED, "u1", UUID.randomUUID());

        assertThat(repository.findByStateIn(List.of(ServiceRolloutState.RUNNING)))
                .extracting(ServiceRollout::getId).containsExactly(running.getId());
        assertThat(repository.findByStateWithTargetInState(ServiceRolloutState.CANCELLED, ServiceRolloutTargetState.RUNNING))
                .extracting(ServiceRollout::getId).containsExactly(cancelled.getId());
        assertThat(repository.findServiceInstanceIdsOfTargets(
                List.of(ServiceRolloutState.PENDING, ServiceRolloutState.RUNNING, ServiceRolloutState.PAUSED),
                List.of(ServiceRolloutTargetState.PENDING, ServiceRolloutTargetState.RUNNING)))
                .containsExactly(busy);
        assertThat(repository.findByCreatedByOrderByCreatedDesc("u1")).hasSize(2);
    }
}
