package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyEnforcement;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependencyScope;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutMode;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState.PENDING;
import static org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState.SKIPPED;
import static org.eclipse.slm.service_management.features.service_rollouts.impl.RolloutTestFixture.CREATOR;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rollout planner checks the dependents of the offering against the state after the whole rollout, with the real
 * {@link OfferingDependencyChecker}: all instances of the offering run 1.0.0 and the rollout updates them to 2.0.0,
 * while an agent (another offering) needs the offering in {@code >=1.0.0 <2.0.0} anywhere (scope ANY).
 */
class ServiceRolloutDependencyPlanningTest {

    private final RolloutTestFixture f;
    private final ServiceInstance agentInstance;
    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final ServiceOfferingVersionJpaRepository versionRepository = mock(ServiceOfferingVersionJpaRepository.class);
    private final ServiceOfferingJpaRepository offeringRepository = mock(ServiceOfferingJpaRepository.class);
    private final List<ServiceInstance> allInstances = new ArrayList<>();

    ServiceRolloutDependencyPlanningTest() throws Exception {
        f = new RolloutTestFixture(3);
        var agent = new ServiceOffering(UUID.randomUUID());
        agent.setName("Agent");
        var agentVersion = new ServiceOfferingVersion(UUID.randomUUID(), agent, "1.0.0",
                new DockerContainerDeploymentDefinition());
        agentVersion.setDependencies(List.of(new ServiceOfferingVersionDependency(f.offering.getId(),
                ">=1.0.0 <2.0.0", ServiceOfferingVersionDependencyScope.ANY)));
        agentInstance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                UUID.randomUUID(), agent.getId(), agentVersion.getId(), new ArrayList<>(), new ArrayList<>());

        Map<UUID, ServiceOfferingVersion> versions = Map.of(f.v1.getId(), f.v1, f.v2.getId(), f.v2,
                agentVersion.getId(), agentVersion);
        when(versionRepository.findById(any())).thenAnswer(i -> Optional.ofNullable(versions.get((UUID) i.getArgument(0))));
        when(offeringRepository.findById(any())).thenAnswer(i -> Optional.of(
                f.offering.getId().equals(i.getArgument(0)) ? f.offering : agent));
        allInstances.addAll(f.instances);
        allInstances.add(agentInstance);
        when(persistence.getAllUnfiltered()).thenAnswer(i -> allInstances);
        when(persistence.getAccessible(any())).thenAnswer(i -> allInstances);
        when(persistence.getByResourceIdUnfiltered(any())).thenAnswer(i -> allInstances.stream()
                .filter(instance -> instance.getResourceId().equals(i.getArgument(0))).toList());
    }

    /** Lets the fixture's checker mock answer like a real checker with the given enforcement. */
    private void realChecker(OfferingDependencyEnforcement enforcement) {
        var real = new OfferingDependencyChecker(persistence, versionRepository, offeringRepository, enforcement);
        when(f.dependencyChecker.getEnforcement()).thenReturn(enforcement);
        when(f.dependencyChecker.check(any(ServiceOfferingVersion.class), any(), any()))
                .thenAnswer(i -> real.check(i.<ServiceOfferingVersion>getArgument(0), i.getArgument(1), i.getArgument(2)));
        when(f.dependencyChecker.checkDependentsAfter(any(), any(), any()))
                .thenAnswer(i -> real.checkDependentsAfter(i.getArgument(0), i.getArgument(1), i.getArgument(2)));
    }

    @Test
    void enforceSkipsEveryTargetThatTheDependentNeedsAndRefusesTheEmptyPlan() throws Exception {
        realChecker(OfferingDependencyEnforcement.ENFORCE);
        var request = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());

        var preview = f.handler.preview(request, f.jwt(CREATOR, false));

        // Checked one by one, only the last target would break the agent and the rollout would fail halfway
        assertThat(preview.getTargets()).extracting(ServiceRolloutTarget::getState)
                .containsExactly(SKIPPED, SKIPPED, SKIPPED);
        assertThat(preview.getTargets()).allSatisfy(target -> assertThat(target.getMessage())
                .startsWith(ServiceRolloutPlanner.MESSAGE_DEPENDENCIES_VIOLATED)
                .contains(agentInstance.getId().toString()));

        assertThatThrownBy(() -> f.handler.create(request, f.jwt(CREATOR, false)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        verify(f.serviceInstancesHandler, never()).updateServiceInstanceToVersion(any(), any(), any(), any(), any(), any());
    }

    @Test
    void enforcePlansTheRolloutIfAnInstanceOutsideItKeepsTheDependentFulfilled() {
        realChecker(OfferingDependencyEnforcement.ENFORCE);
        var request = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());
        request.setServiceInstanceIds(List.of(f.instances.get(0).getId(), f.instances.get(1).getId()));

        var preview = f.handler.preview(request, f.jwt(CREATOR, false));

        assertThat(preview.getTargets()).extracting(ServiceRolloutTarget::getState).containsExactly(PENDING, PENDING);
        assertThat(preview.getTargets()).allSatisfy(target -> assertThat(target.getMessage()).isNull());
    }

    @Test
    void warnPlansEveryTargetWithAWarning() {
        realChecker(OfferingDependencyEnforcement.WARN);
        var request = f.request(ServiceRolloutMode.UPDATE_TO_VERSION, f.v2.getId());

        var rollout = f.handler.create(request, f.jwt(CREATOR, false));

        assertThat(rollout.getTargets()).extracting(ServiceRolloutTarget::getState)
                .containsExactly(PENDING, PENDING, PENDING);
        assertThat(rollout.getTargets()).allSatisfy(target -> assertThat(target.getMessage())
                .startsWith(ServiceRolloutPlanner.MESSAGE_DEPENDENCIES_WARNING)
                .contains(agentInstance.getId().toString()));
    }
}
