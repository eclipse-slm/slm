package org.eclipse.slm.service_management.features.service_deployment.impl.dependencies;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyEnforcement;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolation;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolationReason;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependencyScope;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferingDependencyCheckerTest {

    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final ServiceOfferingVersionJpaRepository versionRepository = mock(ServiceOfferingVersionJpaRepository.class);
    private final ServiceOfferingJpaRepository offeringRepository = mock(ServiceOfferingJpaRepository.class);
    private final UserContext user = new UserContext(Set.of("group"), false);

    private final Map<UUID, ServiceOfferingVersion> versions = new HashMap<>();
    private final List<ServiceInstance> instances = new ArrayList<>();

    private final UUID resource = UUID.randomUUID();
    private final UUID otherResource = UUID.randomUUID();
    private ServiceOffering modelServer;
    private ServiceOffering agent;

    @BeforeEach
    void setUp() {
        modelServer = offering("Model server");
        agent = offering("Agent");
        when(versionRepository.findById(any())).thenAnswer(i -> Optional.ofNullable(versions.get((UUID) i.getArgument(0))));
        when(offeringRepository.findById(modelServer.getId())).thenReturn(Optional.of(modelServer));
        when(persistence.getAllUnfiltered()).thenAnswer(i -> instances);
        when(persistence.getAccessible(any())).thenAnswer(i -> instances);
        when(persistence.getByResourceIdUnfiltered(any())).thenAnswer(i -> instances.stream()
                .filter(instance -> instance.getResourceId().equals(i.getArgument(0))).toList());
    }

    private static ServiceOffering offering(String name) {
        var offering = new ServiceOffering();
        offering.setId(UUID.randomUUID());
        offering.setName(name);
        return offering;
    }

    private ServiceOfferingVersion version(ServiceOffering offering, String version, ServiceOfferingVersionDependency... dependencies) {
        var v = new ServiceOfferingVersion(UUID.randomUUID(), offering, version, null);
        v.setDependencies(List.of(dependencies));
        versions.put(v.getId(), v);
        return v;
    }

    private ServiceInstance instance(ServiceOfferingVersion version, UUID resourceId) {
        var instance = new ServiceInstance(UUID.randomUUID(), List.of(), Map.of(), resourceId, UUID.randomUUID(),
                version.getServiceOffering().getId(), version.getId(), List.of(), List.of());
        instances.add(instance);
        return instance;
    }

    private ServiceOfferingVersionDependency needsModelServer(String range, ServiceOfferingVersionDependencyScope scope) {
        return new ServiceOfferingVersionDependency(modelServer.getId(), range, scope);
    }

    private OfferingDependencyChecker checker(OfferingDependencyEnforcement enforcement) {
        return new OfferingDependencyChecker(persistence, versionRepository, offeringRepository, enforcement);
    }

    @Test
    void versionWithoutDependenciesHasNoViolations() throws Exception {
        var v = version(agent, "1.0.0");

        assertThat(checker(OfferingDependencyEnforcement.WARN).check(agent.getId(), v.getId(), resource, user)).isEmpty();
        verify(persistence, never()).getAccessible(any());
    }

    @Test
    void sameResourceDependencyIsFulfilledOnlyByInstanceOnTheResource() throws Exception {
        var v = version(agent, "2.0.0", needsModelServer(">=1.2.0 <2.0.0", ServiceOfferingVersionDependencyScope.SAME_RESOURCE));
        instance(version(modelServer, "1.5.0"), otherResource);

        var violations = checker(OfferingDependencyEnforcement.WARN).check(agent.getId(), v.getId(), resource, user);
        assertThat(violations).singleElement().satisfies(violation -> {
            assertThat(violation.reason()).isEqualTo(OfferingDependencyViolationReason.MISSING);
            assertThat(violation.message()).contains("Model server").contains(resource.toString());
        });

        instance(version(modelServer, "1.5.0"), resource);
        assertThat(checker(OfferingDependencyEnforcement.WARN).check(agent.getId(), v.getId(), resource, user)).isEmpty();
    }

    @Test
    void versionOfAnotherOfferingIsNotFound() {
        var v = version(agent, "1.0.0");

        assertThatThrownBy(() -> checker(OfferingDependencyEnforcement.WARN).check(modelServer.getId(), v.getId(), resource, user))
                .isInstanceOf(ServiceOfferingVersionNotFoundException.class);
    }

    @Test
    void sameResourceDoesNotTellVersionsOfInstancesTheUserCannotAccess() throws Exception {
        var v = version(agent, "2.0.0", needsModelServer(">=1.2.0", ServiceOfferingVersionDependencyScope.SAME_RESOURCE));
        var foreign = instance(version(modelServer, "1.1.0"), resource);
        when(persistence.getAccessible(any())).thenAnswer(i -> instances.stream()
                .filter(instance -> !instance.getId().equals(foreign.getId())).toList());

        var violations = checker(OfferingDependencyEnforcement.WARN).check(agent.getId(), v.getId(), resource, user);

        assertThat(violations).singleElement().satisfies(violation -> {
            assertThat(violation.reason()).isEqualTo(OfferingDependencyViolationReason.VERSION_MISMATCH);
            assertThat(violation.foundVersions()).isEmpty();
            assertThat(violation.message()).doesNotContain("1.1.0");
        });

        // An instance of another user in a matching version fulfills the dependency
        var matching = instance(version(modelServer, "1.3.0"), resource);
        when(persistence.getAccessible(any())).thenAnswer(i -> instances.stream()
                .filter(instance -> !instance.getId().equals(foreign.getId()) && !instance.getId().equals(matching.getId()))
                .toList());
        assertThat(checker(OfferingDependencyEnforcement.WARN).check(agent.getId(), v.getId(), resource, user)).isEmpty();
    }

    @Test
    void dependencyOnAnOfferingThatDoesNotExistIsMissingOnOrderingAndFulfilledOnceItRuns() throws Exception {
        var notImportedYet = offering("Imported later");
        var v = version(agent, "1.0.0", new ServiceOfferingVersionDependency(notImportedYet.getId(), ">=1.0",
                ServiceOfferingVersionDependencyScope.ANY));

        assertThat(checker(OfferingDependencyEnforcement.WARN).check(agent.getId(), v.getId(), resource, user))
                .singleElement().satisfies(violation -> {
                    assertThat(violation.reason()).isEqualTo(OfferingDependencyViolationReason.MISSING);
                    assertThat(violation.message()).contains(notImportedYet.getId().toString());
                });
        assertThatThrownBy(() -> checker(OfferingDependencyEnforcement.ENFORCE).checkAndEnforce(v, resource, user))
                .isInstanceOf(ResponseStatusException.class);

        // Imported and deployed later
        when(offeringRepository.findById(notImportedYet.getId())).thenReturn(Optional.of(notImportedYet));
        instance(version(notImportedYet, "1.1.0"), otherResource);
        assertThat(checker(OfferingDependencyEnforcement.ENFORCE).checkAndEnforce(v, resource, user)).isEmpty();
    }

    @Test
    void wrongVersionIsAMismatch() throws Exception {
        var v = version(agent, "2.0.0", needsModelServer(">=1.2.0", ServiceOfferingVersionDependencyScope.ANY));
        instance(version(modelServer, "1.1.0"), otherResource);

        var violations = checker(OfferingDependencyEnforcement.WARN).check(agent.getId(), v.getId(), resource, user);

        assertThat(violations).singleElement().satisfies(violation -> {
            assertThat(violation.reason()).isEqualTo(OfferingDependencyViolationReason.VERSION_MISMATCH);
            assertThat(violation.foundVersions()).containsExactly("1.1.0");
        });
    }

    @Test
    void anyScopeUsesTheAccessibleInstances() throws Exception {
        var v = version(agent, "2.0.0", needsModelServer("", ServiceOfferingVersionDependencyScope.ANY));
        instance(version(modelServer, "0.1.0"), otherResource);

        assertThat(checker(OfferingDependencyEnforcement.WARN).check(agent.getId(), v.getId(), resource, user)).isEmpty();
        verify(persistence).getAccessible(user);
    }

    @Test
    void enforceRejectsWarnOnlyReports() {
        var v = version(agent, "2.0.0", needsModelServer(">=1.0", ServiceOfferingVersionDependencyScope.ANY));

        assertThat(checker(OfferingDependencyEnforcement.WARN).checkAndEnforce(v, resource, user)).hasSize(1);
        assertThatThrownBy(() -> checker(OfferingDependencyEnforcement.ENFORCE).checkAndEnforce(v, resource, user))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409")
                .hasMessageContaining("Model server");
    }

    @Test
    void findsDependentsAndWhetherATargetVersionSatisfiesThem() {
        var agentVersion = version(agent, "2.0.0", needsModelServer(">=1.2.0 <2.0.0", ServiceOfferingVersionDependencyScope.SAME_RESOURCE));
        var agentInstance = instance(agentVersion, resource);
        instance(version(agent, "1.0.0"), resource);
        var oldModelServer = version(modelServer, "1.1.0");
        var currentModelServer = version(modelServer, "1.4.0");
        instance(currentModelServer, resource);

        var checker = checker(OfferingDependencyEnforcement.WARN);

        assertThat(checker.findDependents(modelServer.getId(), null)).singleElement().satisfies(dependent -> {
            assertThat(dependent.serviceInstanceId()).isEqualTo(agentInstance.getId());
            assertThat(dependent.resourceId()).isEqualTo(resource);
            assertThat(dependent.satisfiedByVersion()).isNull();
        });
        assertThat(checker.findDependents(modelServer.getId(), oldModelServer.getId()))
                .singleElement().satisfies(dependent -> assertThat(dependent.satisfiedByVersion()).isFalse());
        assertThat(checker.findDependents(modelServer.getId(), currentModelServer.getId()))
                .singleElement().satisfies(dependent -> assertThat(dependent.satisfiedByVersion()).isTrue());
        assertThat(checker.findDependents(agent.getId(), null)).isEmpty();
    }

    @Test
    void versionChangeBreaksDependentsOfScopeAnyOnOtherResourcesUnlessAnotherInstanceFulfilsThem() {
        var agentVersion = version(agent, "2.0.0", needsModelServer(">=1.2.0", ServiceOfferingVersionDependencyScope.ANY));
        var agentInstance = instance(agentVersion, otherResource);
        var oldModelServer = version(modelServer, "1.1.0");
        var modelServerInstance = instance(version(modelServer, "1.4.0"), resource);
        var checker = checker(OfferingDependencyEnforcement.ENFORCE);

        assertThat(checker.checkVersionChange(modelServerInstance, oldModelServer, user)).singleElement()
                .satisfies(violation -> {
                    assertThat(violation.reason()).isEqualTo(OfferingDependencyViolationReason.BREAKS_DEPENDENT);
                    assertThat(violation.message()).contains(agentInstance.getId().toString());
                });
        assertThatThrownBy(() -> checker.checkVersionChangeAndEnforce(modelServerInstance, oldModelServer, user))
                .isInstanceOf(OfferingDependencyViolationException.class);

        // Dependents of other users are not named
        when(persistence.getAccessible(any())).thenAnswer(i -> List.of(modelServerInstance));
        assertThat(checker.checkVersionChange(modelServerInstance, oldModelServer, user)).singleElement()
                .satisfies(violation -> {
                    assertThat(violation.message()).doesNotContain(agentInstance.getId().toString())
                            .contains("can not access");
                    assertThat(violation.serviceOfferingVersionId()).isNull();
                    assertThat(violation.dependency()).isNull();
                });

        instance(version(modelServer, "1.3.0"), otherResource);
        assertThat(checker.checkVersionChange(modelServerInstance, oldModelServer, user)).isEmpty();
    }

    @Test
    void onBehalfChecksWithTheSystemsInstancesButTellsNothingTheRequesterMightNotSee() {
        var agentVersion = version(agent, "2.0.0", needsModelServer(">=1.2.0", ServiceOfferingVersionDependencyScope.SAME_RESOURCE));
        var agentInstance = instance(agentVersion, resource);
        var oldModelServer = version(modelServer, "1.1.0");
        var modelServerInstance = instance(version(modelServer, "1.4.0"), resource);
        // the system sees every instance
        var system = new UserContext(Set.of(), true);

        assertThatThrownBy(() -> checker(OfferingDependencyEnforcement.ENFORCE)
                .checkVersionChangeAndEnforceOnBehalf(modelServerInstance, oldModelServer, system))
                .isInstanceOfSatisfying(OfferingDependencyViolationException.class, e -> {
                    assertThat(e.getReason()).doesNotContain(agentInstance.getId().toString()).contains("can not access");
                    assertThat(e.getViolations()).singleElement().satisfies(violation -> {
                        assertThat(violation.serviceOfferingVersionId()).isNull();
                        assertThat(violation.dependency()).isNull();
                    });
                });

        // Forward direction: versions of the instances found are not told either
        var newAgent = version(agent, "3.0.0", needsModelServer(">=2.0.0", ServiceOfferingVersionDependencyScope.SAME_RESOURCE));
        assertThatThrownBy(() -> checker(OfferingDependencyEnforcement.ENFORCE)
                .checkVersionChangeAndEnforceOnBehalf(agentInstance, newAgent, system))
                .isInstanceOfSatisfying(OfferingDependencyViolationException.class, e -> {
                    assertThat(e.getReason()).doesNotContain("1.4.0");
                    assertThat(e.getViolations()).singleElement()
                            .satisfies(violation -> assertThat(violation.foundVersions()).isEmpty());
                });
        assertThatThrownBy(() -> checker(OfferingDependencyEnforcement.ENFORCE)
                .checkAndEnforceOnBehalf(newAgent, resource, system))
                .isInstanceOfSatisfying(OfferingDependencyViolationException.class,
                        e -> assertThat(e.getReason()).doesNotContain("1.4.0"));

        // The same check for the user names what the user can access
        assertThat(checker(OfferingDependencyEnforcement.WARN).checkVersionChange(modelServerInstance, oldModelServer, user))
                .singleElement().satisfies(violation -> assertThat(violation.message())
                        .contains(agentInstance.getId().toString()));
    }

    @Test
    void targetVersionWithoutNameBreaksTheDependentWithoutTellingAVersion() {
        var agentVersion = version(agent, "2.0.0", needsModelServer(">=1.2.0", ServiceOfferingVersionDependencyScope.SAME_RESOURCE));
        instance(agentVersion, resource);
        var modelServerInstance = instance(version(modelServer, "1.4.0"), resource);
        // e.g. a row whose version column is empty (the entity declares it non-null, the database may not)
        var unnamed = mock(ServiceOfferingVersion.class);
        when(unnamed.getId()).thenReturn(UUID.randomUUID());
        when(unnamed.getVersion()).thenReturn(null);

        assertThat(checker(OfferingDependencyEnforcement.WARN).checkDependentsAfter(modelServer.getId(),
                Map.of(modelServerInstance.getId(), unnamed), user).get(modelServerInstance.getId()))
                .singleElement().satisfies(violation -> {
                    assertThat(violation.reason()).isEqualTo(OfferingDependencyViolationReason.BREAKS_DEPENDENT);
                    assertThat(violation.foundVersions()).isEmpty();
                    assertThat(violation.message()).contains(unnamed.getId().toString());
                });
    }
}
