package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyEnforcement;
import org.eclipse.slm.service_management.features.service_deployment.api.dependencies.OfferingDependencyViolationReason;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyViolationException;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService;
import org.eclipse.slm.service_management.features.service_deployment.impl.undeployment.ServiceUndeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependencyScope;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionJpaRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.jwt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Update and rollback of a single instance run the dependency check between service offerings (both directions)
 * before a job is started or gated, with the real {@link OfferingDependencyChecker}.
 */
class ServiceInstancesHandlerDependencyTest {

    private final ServiceUpdateHandler serviceUpdateHandler = mock(ServiceUpdateHandler.class);
    private final ServiceUndeploymentHandler undeploymentHandler = mock(ServiceUndeploymentHandler.class);
    private final ServiceOrderJpaRepository orders = mock(ServiceOrderJpaRepository.class);
    private final ServiceInstancePersistence persistence = mock(ServiceInstancePersistence.class);
    private final ServiceOfferingHandler offeringHandler = mock(ServiceOfferingHandler.class);
    private final ServiceOfferingVersionJpaRepository versionRepository = mock(ServiceOfferingVersionJpaRepository.class);
    private final ServiceOfferingJpaRepository offeringRepository = mock(ServiceOfferingJpaRepository.class);
    private final JobGateService jobGateService = mock(JobGateService.class);

    private final Map<UUID, ServiceOfferingVersion> versions = new HashMap<>();
    private final List<ServiceInstance> instances = new ArrayList<>();
    private final Map<UUID, List<ServiceOrder>> ordersByInstance = new HashMap<>();
    private final UUID resource = UUID.randomUUID();

    private ServiceOffering modelServer;
    private ServiceOffering agent;
    private ServiceOfferingVersion modelServer1;
    private ServiceOfferingVersion modelServer2;
    private ServiceOfferingVersion agent1;
    private ServiceOfferingVersion agent2;
    private ServiceInstance modelServerInstance;
    private ServiceInstance agentInstance;

    @BeforeEach
    void setUp() throws Exception {
        modelServer = offering("Model server");
        agent = offering("Agent");
        modelServer1 = version(modelServer, "1.0.0");
        modelServer2 = version(modelServer, "2.0.0");
        agent1 = version(agent, "1.0.0", needsModelServer(">=2.0.0"));
        agent2 = version(agent, "2.0.0", needsModelServer(">=3.0.0"));

        // The model server ran on 1.0.0 and was updated to 2.0.0; the agent needs >= 2.0.0 on the same resource
        modelServerInstance = instance(modelServer2, resource);
        order(modelServerInstance, modelServer1, ServiceOrderType.DEPLOY, 1);
        order(modelServerInstance, modelServer2, ServiceOrderType.UPDATE, 2);
        agentInstance = instance(agent1, resource);
        order(agentInstance, agent1, ServiceOrderType.DEPLOY, 3);

        when(versionRepository.findById(any())).thenAnswer(i -> Optional.ofNullable(versions.get((UUID) i.getArgument(0))));
        when(offeringRepository.findById(any())).thenAnswer(i -> Optional.of(
                ((UUID) i.getArgument(0)).equals(modelServer.getId()) ? modelServer : agent));
        when(persistence.getById(any(), any(), any())).thenAnswer(i -> instances.stream()
                .filter(instance -> instance.getId().equals(i.getArgument(0))).findFirst());
        when(persistence.getAllUnfiltered()).thenAnswer(i -> instances);
        when(persistence.getAccessible(any())).thenAnswer(i -> instances);
        when(persistence.getByResourceIdUnfiltered(any())).thenAnswer(i -> instances.stream()
                .filter(instance -> instance.getResourceId().equals(i.getArgument(0))).toList());
        when(orders.findByServiceInstanceId(any())).thenAnswer(i -> ordersByInstance.getOrDefault(
                (UUID) i.getArgument(0), List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private ServiceOffering offering(String name) throws Exception {
        var offering = new ServiceOffering(UUID.randomUUID());
        offering.setName(name);
        when(offeringHandler.getServiceOfferingById(offering.getId())).thenReturn(offering);
        return offering;
    }

    private ServiceOfferingVersion version(ServiceOffering offering, String version,
                                           ServiceOfferingVersionDependency... dependencies) {
        var v = new ServiceOfferingVersion(UUID.randomUUID(), offering, version, new DockerContainerDeploymentDefinition());
        v.setDependencies(List.of(dependencies));
        offering.getVersions().add(v);
        versions.put(v.getId(), v);
        return v;
    }

    private ServiceOfferingVersionDependency needsModelServer(String range) {
        return new ServiceOfferingVersionDependency(modelServer.getId(), range,
                ServiceOfferingVersionDependencyScope.SAME_RESOURCE);
    }

    private ServiceInstance instance(ServiceOfferingVersion version, UUID resourceId) {
        var instance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), resourceId,
                UUID.randomUUID(), version.getServiceOffering().getId(), version.getId(), new ArrayList<>(),
                new ArrayList<>());
        instances.add(instance);
        return instance;
    }

    private void order(ServiceInstance instance, ServiceOfferingVersion version, ServiceOrderType type, int day) {
        var o = new ServiceOrder(UUID.randomUUID());
        o.setServiceInstanceId(instance.getId());
        o.setServiceOfferingVersionId(version.getId());
        o.setContentHash(version.getContentHash());
        o.setType(type);
        o.setServiceOrderResult(ServiceOrderResult.SUCCESSFULL);
        o.setCreated(new Date(day * 86_400_000L));
        ordersByInstance.computeIfAbsent(instance.getId(), id -> new ArrayList<>()).add(o);
    }

    private ServiceInstancesHandler handler(OfferingDependencyEnforcement enforcement) {
        var checker = new OfferingDependencyChecker(persistence, versionRepository, offeringRepository, enforcement);
        return new ServiceInstancesHandler(undeploymentHandler, serviceUpdateHandler, null, offeringHandler, orders, persistence,
                null, jobGateService, checker);
    }

    @Test
    void updateIsBlockedByAMissingDependencyBeforeItIsGated() {
        var handler = handler(OfferingDependencyEnforcement.ENFORCE);

        assertThatThrownBy(() -> handler.updateServiceInstanceToVersion(agentInstance.getId(), agent2.getId(), jwt()))
                .isInstanceOfSatisfying(OfferingDependencyViolationException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getViolations()).singleElement().satisfies(v ->
                            assertThat(v.reason()).isEqualTo(OfferingDependencyViolationReason.VERSION_MISMATCH));
                    assertThat(e.getReason()).contains("Model server").contains(">=3.0.0");
                });
        verifyNoInteractions(serviceUpdateHandler, jobGateService);
    }

    @Test
    void updateWithWarnEnforcementRunsDespiteTheViolation() throws Exception {
        handler(OfferingDependencyEnforcement.WARN).updateServiceInstanceToVersion(agentInstance.getId(), agent2.getId(),
                jwt());

        verify(serviceUpdateHandler).updateServiceInstance(any(), eq(agentInstance), eq(agent2),
                eq(ServiceOrderType.UPDATE), isNull(), isNull(), isNull(), isNull());
    }

    @Test
    void rollbackThatWouldBreakADependentIsBlocked() {
        var handler = handler(OfferingDependencyEnforcement.ENFORCE);

        assertThatThrownBy(() -> handler.rollbackServiceInstance(modelServerInstance.getId(), modelServer1.getId(),
                "back", jwt()))
                .isInstanceOfSatisfying(OfferingDependencyViolationException.class, e -> {
                    assertThat(e.getViolations()).singleElement().satisfies(v -> {
                        assertThat(v.reason()).isEqualTo(OfferingDependencyViolationReason.BREAKS_DEPENDENT);
                        assertThat(v.serviceOfferingVersionId()).isEqualTo(agent1.getId());
                        assertThat(v.foundVersions()).containsExactly("1.0.0");
                    });
                    assertThat(e.getReason()).contains(agentInstance.getId().toString());
                });
        verifyNoInteractions(serviceUpdateHandler, jobGateService);
    }

    @Test
    void rollbackIsAllowedIfAnotherInstanceOnTheResourceStillFulfilsTheDependent() throws Exception {
        instance(modelServer2, resource);

        handler(OfferingDependencyEnforcement.ENFORCE).rollbackServiceInstance(modelServerInstance.getId(),
                modelServer1.getId(), null, jwt());

        verify(serviceUpdateHandler).updateServiceInstance(any(), eq(modelServerInstance), eq(modelServer1),
                eq(ServiceOrderType.ROLLBACK), isNull(), isNull(), isNull());
    }

    @Test
    void dependentOnAnotherResourceIsNotAffected() throws Exception {
        instances.remove(agentInstance);
        instance(agent1, UUID.randomUUID());

        handler(OfferingDependencyEnforcement.ENFORCE).rollbackServiceInstance(modelServerInstance.getId(),
                modelServer1.getId(), null, jwt());

        verify(serviceUpdateHandler).updateServiceInstance(any(), eq(modelServerInstance), eq(modelServer1),
                eq(ServiceOrderType.ROLLBACK), isNull(), isNull(), isNull());
    }

    @Test
    void dependentThatIsNotFulfilledBeforeTheChangeDoesNotBlockIt() throws Exception {
        // agent 2 needs >= 3.0.0, the current model server 2.0.0 does not fulfil it either
        instances.remove(agentInstance);
        instance(agent2, resource);

        handler(OfferingDependencyEnforcement.ENFORCE).rollbackServiceInstance(modelServerInstance.getId(),
                modelServer1.getId(), null, jwt());

        verify(serviceUpdateHandler).updateServiceInstance(any(), eq(modelServerInstance), eq(modelServer1),
                eq(ServiceOrderType.ROLLBACK), isNull(), isNull(), isNull());
    }

    @Test
    void directRestUpdateGoesThroughTheCheck() {
        SecurityContextHolder.getContext().setAuthentication(jwt());
        var controller = new ServiceInstancesRestController(handler(OfferingDependencyEnforcement.ENFORCE), null, null);

        assertThatThrownBy(() -> controller.updateServiceInstanceToVersion(agentInstance.getId(), agent2.getId()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> controller.rollbackServiceInstance(modelServerInstance.getId(), modelServer1.getId(),
                null))
                .isInstanceOf(OfferingDependencyViolationException.class);
        verifyNoInteractions(serviceUpdateHandler, jobGateService);
    }

    @Test
    void dependencyCheckEndpointReportsBothDirectionsWithoutStartingAnything() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(jwt());
        var controller = new ServiceInstancesRestController(handler(OfferingDependencyEnforcement.ENFORCE), null, null);

        assertThat(controller.checkServiceInstanceVersionChangeDependencies(modelServerInstance.getId(),
                modelServer1.getId()).getBody()).singleElement()
                .satisfies(v -> assertThat(v.reason()).isEqualTo(OfferingDependencyViolationReason.BREAKS_DEPENDENT));
        assertThat(controller.checkServiceInstanceVersionChangeDependencies(agentInstance.getId(), agent2.getId())
                .getBody()).singleElement()
                .satisfies(v -> assertThat(v.reason()).isEqualTo(OfferingDependencyViolationReason.VERSION_MISMATCH));
        assertThat(controller.checkServiceInstanceVersionChangeDependencies(agentInstance.getId(), agent1.getId())
                .getBody()).isEmpty();
        assertThatThrownBy(() -> controller.checkServiceInstanceVersionChangeDependencies(agentInstance.getId(),
                modelServer1.getId()))
                .isInstanceOf(org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings
                        .exceptions.ServiceOfferingVersionNotFoundException.class);
        verifyNoInteractions(serviceUpdateHandler, jobGateService);
    }

    @Test
    void undeployingAnInstanceThatADependentNeedsIsBlockedBeforeTheJob() {
        var handler = handler(OfferingDependencyEnforcement.ENFORCE);

        assertThatThrownBy(() -> handler.deleteServiceInstanceOfUser(modelServerInstance.getId(), jwt()))
                .isInstanceOfSatisfying(OfferingDependencyViolationException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getViolations()).singleElement().satisfies(v -> {
                        assertThat(v.reason()).isEqualTo(OfferingDependencyViolationReason.BREAKS_DEPENDENT);
                        assertThat(v.serviceOfferingVersionId()).isEqualTo(agent1.getId());
                    });
                    assertThat(e.getReason()).contains(agentInstance.getId().toString());
                });
        verifyNoInteractions(undeploymentHandler, jobGateService);
    }

    @Test
    void undeployingWithWarnEnforcementRunsDespiteTheDependent() throws Exception {
        handler(OfferingDependencyEnforcement.WARN).deleteServiceInstanceOfUser(modelServerInstance.getId(), jwt());

        verify(undeploymentHandler).deleteService(any(), eq(modelServerInstance), isNull(), isNull());
    }

    @Test
    void undeployingIsAllowedIfAnotherInstanceStillFulfilsTheDependent() throws Exception {
        instance(modelServer2, resource);

        handler(OfferingDependencyEnforcement.ENFORCE).deleteServiceInstanceOfUser(modelServerInstance.getId(), jwt());

        verify(undeploymentHandler).deleteService(any(), eq(modelServerInstance), isNull(), isNull());
    }

    @Test
    void undeployingTheDependentItselfIsAlwaysAllowed() throws Exception {
        handler(OfferingDependencyEnforcement.ENFORCE).deleteServiceInstanceOfUser(agentInstance.getId(), jwt());

        verify(undeploymentHandler).deleteService(any(), eq(agentInstance), isNull(), isNull());
    }

    @Test
    void undeployingIsAllowedIfTheDependentIsOnAnotherResourceOrNotFulfilledAnyway() throws Exception {
        instances.remove(agentInstance);
        instance(agent1, UUID.randomUUID());
        instance(agent2, resource);

        handler(OfferingDependencyEnforcement.ENFORCE).deleteServiceInstanceOfUser(modelServerInstance.getId(), jwt());

        verify(undeploymentHandler).deleteService(any(), eq(modelServerInstance), isNull(), isNull());
    }

    @Test
    void removalDependencyCheckEndpointReportsDependentsWithoutUndeploying() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(jwt());
        var controller = new ServiceInstancesRestController(handler(OfferingDependencyEnforcement.ENFORCE), null, null);

        assertThat(controller.checkServiceInstanceRemovalDependencies(modelServerInstance.getId()).getBody())
                .singleElement()
                .satisfies(v -> assertThat(v.reason()).isEqualTo(OfferingDependencyViolationReason.BREAKS_DEPENDENT));
        assertThat(controller.checkServiceInstanceRemovalDependencies(agentInstance.getId()).getBody()).isEmpty();
        verifyNoInteractions(undeploymentHandler, jobGateService);
    }
}
