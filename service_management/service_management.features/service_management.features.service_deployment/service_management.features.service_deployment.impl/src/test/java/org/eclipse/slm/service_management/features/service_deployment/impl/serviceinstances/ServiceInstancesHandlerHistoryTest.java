package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceUpdateException;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.jwt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.*;

class ServiceInstancesHandlerHistoryTest {

    private ServiceUpdateHandler serviceUpdateHandler;
    private ServiceOrderJpaRepository orders;
    private ServiceInstancePersistence persistence;
    private ServiceInstancesHandler handler;
    private ServiceInstance instance;
    private ServiceOfferingVersion v1, v2;
    private final List<ServiceOrder> orderList = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        serviceUpdateHandler = mock(ServiceUpdateHandler.class);
        orders = mock(ServiceOrderJpaRepository.class);
        persistence = mock(ServiceInstancePersistence.class);
        var offeringHandler = mock(ServiceOfferingHandler.class);
        var offering = new ServiceOffering(UUID.randomUUID());
        v1 = new ServiceOfferingVersion(UUID.randomUUID(), offering, "1.0.0", new DockerContainerDeploymentDefinition());
        v2 = new ServiceOfferingVersion(UUID.randomUUID(), offering, "2.0.0", new DockerContainerDeploymentDefinition());
        offering.getVersions().add(v1);
        offering.getVersions().add(v2);
        when(offeringHandler.getServiceOfferingById(offering.getId())).thenReturn(offering);
        instance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                UUID.randomUUID(), offering.getId(), v2.getId(), new ArrayList<>(), new ArrayList<>());
        when(persistence.getById(eq(instance.getId()), any(), any())).thenReturn(Optional.of(instance));
        when(orders.findByServiceInstanceId(instance.getId())).thenReturn(orderList);
        // No production window: the gate lets every job through (Mockito answers Optional.empty())
        handler = new ServiceInstancesHandler(null, serviceUpdateHandler, null, offeringHandler, orders, persistence, null,
                mock(org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService.class),
                mock(org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker.class));

        orderList.add(order(v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, 1));
        orderList.add(order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, 2));
        orderList.add(order(v1, ServiceOrderType.UPDATE, ServiceOrderResult.FAILED, 3));
    }

    private ServiceOrder order(ServiceOfferingVersion v, ServiceOrderType t, ServiceOrderResult r, int day) {
        var o = new ServiceOrder(UUID.randomUUID());
        o.setServiceInstanceId(instance.getId());
        o.setServiceOfferingVersionId(v.getId());
        o.setContentHash(v.getContentHash());
        o.setType(t);
        o.setServiceOrderResult(r);
        o.setCreated(new Date(day * 86_400_000L));
        return o;
    }

    @Test
    void historyIsNewestFirstAndMarksLatestSuccessfulAsCurrent() throws Exception {
        var history = handler.getHistoryOfServiceInstance(instance.getId(), jwt());

        assertThat(history).extracting("version").containsExactly("1.0.0", "2.0.0", "1.0.0");
        assertThat(history).extracting("current").containsExactly(false, true, false);
        assertThat(history.get(0).getResult()).isEqualTo(ServiceOrderResult.FAILED);
    }

    @Test
    void latestVerifiedOrderIsTheNewestOneWithTheGivenOptionValues() {
        var passed = VerificationState.PASSED;
        var old = order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, 1);
        var newer = order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, 2);
        var otherValue = order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, 3);
        for (var o : List.of(old, newer)) {
            o.setVerificationState(passed);
            o.setServiceOptionValues(List.of(new ServiceOptionValue("app|LIMIT", 7), new ServiceOptionValue("app|MODE", "x")));
        }
        otherValue.setServiceOptionValues(List.of(new ServiceOptionValue("app|LIMIT", 9)));
        when(orders.findByServiceOfferingVersionIdAndContentHashAndVerificationStateIn(eq(v2.getId()),
                eq(v2.getContentHash()), eq(List.of(passed, VerificationState.FAILED))))
                .thenReturn(List.of(newer, otherValue, old));

        assertThat(handler.getLatestVerifiedOrder(v2, Map.of("app|LIMIT", "7"))).contains(newer);
        assertThat(handler.getLatestVerifiedOrder(v2, Map.of())).contains(otherValue);
        assertThat(handler.getLatestVerifiedOrder(v2, Map.of("app|OTHER", "7"))).isEmpty();
    }

    @Test
    void rollbackWithoutTargetUsesPreviousVersion() throws Exception {
        handler.rollbackServiceInstance(instance.getId(), null, "why", jwt());

        verify(serviceUpdateHandler).updateServiceInstance(any(), eq(instance), eq(v1), eq(ServiceOrderType.ROLLBACK), eq("why"), isNull(), isNull());
    }

    @Test
    void readsLookUpTheInstanceForReadingAndJobsForExecuting() throws Exception {
        // EXECUTE/READ let the system role through (approved change request that runs as system), WRITE does not
        handler.getServiceInstanceOfUser(instance.getId(), jwt());
        verify(persistence).getById(eq(instance.getId()), any(), eq(org.eclipse.slm.common.access.AccessMode.READ));

        handler.rollbackServiceInstance(instance.getId(), v1.getId(), null, jwt());
        verify(persistence).getById(eq(instance.getId()), any(), eq(org.eclipse.slm.common.access.AccessMode.EXECUTE));
    }

    @Test
    void rollbackToExplicitVersion() throws Exception {
        handler.rollbackServiceInstance(instance.getId(), v1.getId(), null, jwt());

        verify(serviceUpdateHandler).updateServiceInstance(any(), eq(instance), eq(v1), eq(ServiceOrderType.ROLLBACK), isNull(), isNull(), isNull());
    }

    @Test
    void rollbackIsRefusedIfTheVersionChangedSinceItRan() {
        v1.setVersion("1.0.1");

        assertThatThrownBy(() -> handler.rollbackServiceInstance(instance.getId(), v1.getId(), null, jwt()))
                .isInstanceOf(ServiceInstanceUpdateException.class).hasMessageContaining("has changed");
        verifyNoInteractions(serviceUpdateHandler);
    }

    @Test
    void rollbackIsRefusedForOrdersWithoutContentHash() {
        orderList.forEach(o -> o.setContentHash(null));

        assertThatThrownBy(() -> handler.rollbackServiceInstance(instance.getId(), v1.getId(), null, jwt()))
                .isInstanceOf(ServiceInstanceUpdateException.class).hasMessageContaining("has changed");
    }

    @Test
    void rollbackIsRefusedToAVersionThatFailedItsVerification() {
        orderList.forEach(o -> {
            if (v1.getId().equals(o.getServiceOfferingVersionId())) {
                o.setVerificationState(org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState.FAILED);
            }
        });

        assertThatThrownBy(() -> handler.rollbackServiceInstance(instance.getId(), v1.getId(), null, jwt()))
                .isInstanceOf(ServiceInstanceUpdateException.class).hasMessageContaining("post-deployment check");
    }

    @Test
    void rollbackWithoutPreviousVersionFails() {
        orderList.clear();
        orderList.add(order(v2, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, 1));

        assertThatThrownBy(() -> handler.rollbackServiceInstance(instance.getId(), null, null, jwt()))
                .isInstanceOf(ServiceInstanceUpdateException.class);
    }

    @Test
    void defaultRollbackNeverFlipsBackToTheVersionJustLeft() {
        var seq = new ArrayList<ServiceOrder>();
        seq.add(order(v1, ServiceOrderType.DEPLOY, ServiceOrderResult.SUCCESSFULL, 1));
        seq.add(order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.SUCCESSFULL, 2));
        assertThat(ServiceInstancesHandler.defaultRollbackTarget(seq)).contains(v1.getId());

        seq.add(order(v1, ServiceOrderType.ROLLBACK, ServiceOrderResult.SUCCESSFULL, 3));
        assertThat(ServiceInstancesHandler.defaultRollbackTarget(seq)).isEmpty();

        seq.add(order(v2, ServiceOrderType.UPDATE, ServiceOrderResult.FAILED, 4));
        assertThat(ServiceInstancesHandler.defaultRollbackTarget(seq)).isEmpty();
    }

    @Test
    void rollbackToVersionTheInstanceNeverRanOnIsRejected() {
        var other = new ServiceOfferingVersion(UUID.randomUUID(), v1.getServiceOffering(), "3.0.0",
                new DockerContainerDeploymentDefinition());
        v1.getServiceOffering().getVersions().add(other);

        assertThatThrownBy(() -> handler.rollbackServiceInstance(instance.getId(), other.getId(), null, jwt()))
                .isInstanceOf(ServiceInstanceUpdateException.class);
        verifyNoInteractions(serviceUpdateHandler);
    }
}
