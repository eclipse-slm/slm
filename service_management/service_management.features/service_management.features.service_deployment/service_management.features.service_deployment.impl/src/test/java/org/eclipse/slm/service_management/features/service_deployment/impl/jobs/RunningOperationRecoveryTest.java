package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.service_management.features.service_deployment.api.checks.CheckJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.DeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.undeployment.UndeploymentJobRun;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferings.ServiceOfferingHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RunningOperationRecoveryTest {

    private final java.util.Map<String, RunningServiceOperationEntity> rows = new ConcurrentHashMap<>();
    private RunningOperationStore store;
    private ServiceJobRegistry registry;
    private ServiceInstancePersistence persistence;
    private ServiceOfferingHandler offeringHandler;
    private ServiceOffering offering;
    private ServiceOfferingVersion version;
    private ServiceInstance instance;
    private UpdateJobRun run;

    @BeforeEach
    void setUp() {
        var repository = mock(RunningServiceOperationRepository.class);
        when(repository.save(any())).thenAnswer(i -> {
            RunningServiceOperationEntity e = i.getArgument(0);
            rows.put(e.getKey(), e);
            return e;
        });
        when(repository.findAll()).thenAnswer(i -> new ArrayList<>(rows.values()));
        org.mockito.Mockito.doAnswer(i -> rows.remove(i.<String>getArgument(0))).when(repository).deleteById(any());
        store = new RunningOperationStore(repository);
        registry = new ServiceJobRegistry(mock(AnsibleJobSubmitter.class), 15, 90, java.time.Clock.systemUTC());
        registry.setRunningOperationStore(store);

        offering = new ServiceOffering(UUID.randomUUID());
        version = new ServiceOfferingVersion(UUID.randomUUID(), offering, "2.0.0",
                new org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.docker.container.DockerContainerDeploymentDefinition());
        offering.getVersions().add(version);
        instance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(), UUID.randomUUID(),
                UUID.randomUUID(), offering.getId(), UUID.randomUUID(), new ArrayList<>(), new ArrayList<>());
        persistence = mock(ServiceInstancePersistence.class);
        when(persistence.getByIdUnfiltered(instance.getId())).thenReturn(Optional.of(instance));
        offeringHandler = mock(ServiceOfferingHandler.class);
        try {
            when(offeringHandler.getServiceOfferingById(offering.getId())).thenReturn(offering);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        var order = new ServiceOrder();
        order.setServiceInstanceId(instance.getId());
        order.setDeploymentCapabilityServiceId(UUID.randomUUID());
        order.setServiceOfferingVersionId(version.getId());
        order.setType(ServiceOrderType.ROLLBACK);
        order.setTriggeredBy("system:post-deployment-check");
        order.setOnBehalfOf("approver-sub");
        order.setReason("Automatic rollback");
        order.setContentHash("abc");
        run = new UpdateJobRun("user-1", instance.getId(), order, instance.getResourceId(), version);
        run.setAnsibleJobId(UUID.randomUUID());
        run.setSubmittedAt(java.time.Instant.parse("2026-12-21T10:00:00Z"));
        order.setAnsibleJobId(run.getAnsibleJobId());
    }

    private ServiceJobRegistry restart() {
        var fresh = new ServiceJobRegistry(mock(AnsibleJobSubmitter.class), 15, 90, java.time.Clock.systemUTC());
        fresh.setRunningOperationStore(store);
        new RunningOperationRecovery(store, fresh, persistence, offeringHandler).afterPropertiesSet();
        return fresh;
    }

    @Test
    void aRunningUpdateSurvivesARestartAndIsCompletedByItsEvent() {
        store.save(run);
        assertThat(rows).containsKey(run.getKey());

        var fresh = restart();

        var event = new AnsibleJobEventMessage(run.getAnsibleJobId(), AnsibleJobStatus.SUCCESSFUL,
                new JobCorrelation(ServiceJobRun.CORRELATION_TYPE_UPDATE, instance.getId().toString()), null, null, null);
        var claimed = fresh.claim(event);
        assertThat(claimed).isPresent();
        var restored = (UpdateJobRun) claimed.get();
        assertThat(restored.getServiceOrder().getType()).isEqualTo(ServiceOrderType.ROLLBACK);
        assertThat(restored.getServiceOrder().getOnBehalfOf()).isEqualTo("approver-sub");
        assertThat(restored.getServiceOrder().getId()).isEqualTo(run.getServiceOrder().getId());
        assertThat(restored.getServiceOrder().isNew()).isTrue();
        assertThat(restored.getServiceOfferingVersion()).isSameAs(version);
        assertThat(restored.getUserUuid()).isEqualTo("user-1");
        assertThat(restored.getAnsibleJobId()).isEqualTo(run.getAnsibleJobId());
        // completed: the stored row is gone
        assertThat(rows).isEmpty();
    }

    @Test
    void anOperationOfAVanishedInstanceIsDropped() {
        store.save(run);
        when(persistence.getByIdUnfiltered(instance.getId())).thenReturn(Optional.empty());

        var fresh = restart();

        assertThat(fresh.find(run.getKey())).isEmpty();
        assertThat(rows).isEmpty();
    }

    @Test
    void anUnreadableRowIsDroppedAndDoesNotStopTheStart() {
        var broken = new RunningServiceOperationEntity();
        broken.setKey("SERVICE_UPDATE:" + UUID.randomUUID());
        broken.setServiceInstanceId(UUID.randomUUID());
        broken.setPayload("{not json");
        rows.put(broken.getKey(), broken);
        store.save(run);

        var fresh = restart();

        assertThat(fresh.find(run.getKey())).isPresent();
        assertThat(rows).containsOnlyKeys(run.getKey());
    }

    private AnsibleJobEventMessage finalEvent(ServiceJobRun r) {
        return new AnsibleJobEventMessage(r.getAnsibleJobId(), AnsibleJobStatus.SUCCESSFUL,
                new JobCorrelation(r.getCorrelationType(), r.getServiceInstanceId().toString()), null, null, null);
    }

    @Test
    void aRunningDeploymentSurvivesARestart() {
        var newInstance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(java.util.List.of("custom")),
                new HashMap<>(java.util.Map.of("k", "v")), UUID.randomUUID(), UUID.randomUUID(), offering.getId(),
                version.getId(), new ArrayList<>(java.util.List.of(8080)), new ArrayList<>());
        var order = new ServiceOrder();
        order.setServiceInstanceId(newInstance.getId());
        order.setDeploymentCapabilityServiceId(newInstance.getCapabilityServiceId());
        order.setOwners(java.util.List.of("/users/owner"));
        order.setOperators(java.util.List.of("/users/agent"));
        order.setOnBehalfOf("approver-sub");
        var deployment = new DeploymentJobRun("user-1", newInstance, order);
        deployment.setAnsibleJobId(UUID.randomUUID());
        deployment.setSubmittedAt(java.time.Instant.parse("2026-12-21T10:00:00Z"));
        when(persistence.getByIdUnfiltered(newInstance.getId())).thenReturn(Optional.empty());
        store.save(deployment);

        var claimed = restart().claim(finalEvent(deployment));

        assertThat(claimed).isPresent();
        var restored = (DeploymentJobRun) claimed.get();
        assertThat(restored.getServiceInstance().getId()).isEqualTo(newInstance.getId());
        assertThat(restored.getServiceInstance().getTags()).containsExactlyElementsOf(newInstance.getTags());
        assertThat(restored.getServiceInstance().getMetaData()).isEqualTo(newInstance.getMetaData());
        assertThat(restored.getServiceInstance().getPorts()).containsExactly(8080);
        assertThat(restored.getServiceOrder().getOwners()).containsExactly("/users/owner");
        assertThat(restored.getServiceOrder().getOperators()).containsExactly("/users/agent");
        assertThat(restored.getServiceOrder().getOnBehalfOf()).isEqualTo("approver-sub");
        assertThat(restored.getServiceOrder().isNew()).isTrue();
        assertThat(restored.getUserUuid()).isEqualTo("user-1");
        assertThat(rows).isEmpty();
    }

    @Test
    void aDeploymentWhoseInstanceAlreadyExistsIsDropped() {
        var order = new ServiceOrder();
        order.setServiceInstanceId(instance.getId());
        var deployment = new DeploymentJobRun("user-1", instance, order);
        deployment.setAnsibleJobId(UUID.randomUUID());
        store.save(deployment);

        var fresh = restart();

        assertThat(fresh.find(deployment.getKey())).isEmpty();
        assertThat(rows).isEmpty();
    }

    @Test
    void aRunningUndeploymentSurvivesARestart() {
        var undeployment = new UndeploymentJobRun("user-1", instance.getId(), instance.getResourceId());
        undeployment.setOnBehalfOf("approver-sub");
        undeployment.setChangeRequestId(UUID.randomUUID());
        undeployment.setRequestedVia("slm-ui");
        undeployment.setAnsibleJobId(UUID.randomUUID());
        store.save(undeployment);

        var claimed = restart().claim(finalEvent(undeployment));

        assertThat(claimed).isPresent();
        var restored = (UndeploymentJobRun) claimed.get();
        assertThat(restored.getResourceId()).isEqualTo(instance.getResourceId());
        assertThat(restored.getOnBehalfOf()).isEqualTo("approver-sub");
        assertThat(restored.getChangeRequestId()).isEqualTo(undeployment.getChangeRequestId());
        assertThat(restored.getRequestedVia()).isEqualTo("slm-ui");
        assertThat(rows).isEmpty();
    }

    @Test
    void anUndeploymentOfAnInstanceThatIsGoneIsDropped() {
        var undeployment = new UndeploymentJobRun("user-1", instance.getId(), instance.getResourceId());
        undeployment.setAnsibleJobId(UUID.randomUUID());
        store.save(undeployment);
        when(persistence.getByIdUnfiltered(instance.getId())).thenReturn(Optional.empty());

        assertThat(restart().find(undeployment.getKey())).isEmpty();
        assertThat(rows).isEmpty();
    }

    @Test
    void aCheckIsNotStored() {
        var check = new CheckJobRun("user-1", instance.getId(), new java.util.concurrent.CompletableFuture<>());
        check.setAnsibleJobId(UUID.randomUUID());

        store.save(check);

        assertThat(rows).isEmpty();
    }

    @Test
    void aFailingStoreNeverFailsTheOperation() {
        var repository = mock(RunningServiceOperationRepository.class);
        when(repository.save(any())).thenThrow(new IllegalStateException("db down"));
        var failing = new RunningOperationStore(repository);

        failing.save(run);

        verify(repository).save(any());
        verify(repository, never()).deleteById(any());
    }
}
