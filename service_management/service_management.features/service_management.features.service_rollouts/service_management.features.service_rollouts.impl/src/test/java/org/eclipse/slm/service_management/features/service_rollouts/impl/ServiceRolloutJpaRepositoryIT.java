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
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.List;
import java.util.Set;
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
    }

    @Test
    void visibleRolloutsArePagedNewestFirst() {
        var shared = UUID.randomUUID();
        var own = rollout(ServiceRolloutState.COMPLETED, "u1", UUID.randomUUID());
        var withSharedTarget = rollout(ServiceRolloutState.RUNNING, "u2", UUID.randomUUID(), shared);
        var foreign = rollout(ServiceRolloutState.RUNNING, "u3", UUID.randomUUID());
        withSharedTarget.setCreated(new java.util.Date(own.getCreated().getTime() + 1000));
        withSharedTarget.setPausedAt(new java.util.Date());
        repository.saveAndFlush(withSharedTarget);
        var newestFirst = PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "created"));

        var visible = repository.findVisible(null, "u1", Set.of(shared), newestFirst);
        assertThat(visible.getContent()).extracting(ServiceRollout::getId)
                .containsExactly(withSharedTarget.getId(), own.getId());
        assertThat(visible.getContent().get(0).getTargets()).hasSize(2);
        assertThat(visible.getContent().get(0).getPausedAt()).isNotNull();
        assertThat(visible.getTotalElements()).isEqualTo(2);

        var firstPage = repository.findVisible(null, "u1", Set.of(shared), PageRequest.of(0, 1, newestFirst.getSort()));
        assertThat(firstPage.getContent()).extracting(ServiceRollout::getId).containsExactly(withSharedTarget.getId());
        assertThat(firstPage.getTotalElements()).isEqualTo(2);

        assertThat(repository.findVisible(own.getServiceOfferingId(), "u1", Set.of(shared), newestFirst).getContent())
                .extracting(ServiceRollout::getId).containsExactly(own.getId());
        assertThat(repository.findVisible(null, "u4", Set.of(new UUID(0, 0)), newestFirst).getContent()).isEmpty();
        assertThat(repository.findAllOfOffering(null, newestFirst).getTotalElements()).isEqualTo(3);
        assertThat(repository.findAllOfOffering(foreign.getServiceOfferingId(), newestFirst).getContent())
                .extracting(ServiceRollout::getId).containsExactly(foreign.getId());
    }
}
