package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.update.UpdateJobRun;
import org.eclipse.slm.service_management.features.service_deployment.impl.dependencies.OfferingDependencyChecker;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceDeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.jobs.ServiceJobRegistry;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.eclipse.slm.service_management.features.service_deployment.impl.undeployment.ServiceUndeploymentHandler;
import org.eclipse.slm.service_management.features.service_deployment.impl.update.ServiceUpdateHandler;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.jwt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The runner against the real database: waiting jobs after a restart, and two runners at the same time. */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = GatesTestApplication.class)
class GatedJobRunnerJpaTest {

    @Autowired
    private GatedServiceJobJpaRepository jobs;

    private final ServiceUpdateHandler updateHandler = mock(ServiceUpdateHandler.class);
    private final ServiceInstancePersistence instances = mock(ServiceInstancePersistence.class);
    private final ServiceOfferingVersionHandler versions = mock(ServiceOfferingVersionHandler.class);
    private final ServiceJobRegistry registry = mock(ServiceJobRegistry.class);
    private final ServiceInstance instance = new ServiceInstance(UUID.randomUUID(), new ArrayList<>(), new HashMap<>(),
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new ArrayList<>(),
            new ArrayList<>());
    private final UUID profileId = UUID.randomUUID();

    @BeforeEach
    void setUp() throws Exception {
        when(instances.getByIdUnfiltered(instance.getId())).thenReturn(Optional.of(instance));
        when(versions.getServiceOfferingVersionById(any(), any())).thenReturn(mock(ServiceOfferingVersion.class));
        when(registry.find(any())).thenReturn(Optional.empty());
        var run = mock(UpdateJobRun.class);
        when(run.getServiceOrder()).thenReturn(new ServiceOrder(UUID.randomUUID()));
        when(updateHandler.updateServiceInstance(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(run);
    }

    @AfterEach
    void cleanUp() {
        jobs.deleteAll();
    }

    /** A runner as a freshly started service management has it: nothing in memory, only the database. */
    private GatedJobRunner newRunner(ProductionWindows windows) {
        var service = new JobGateService(windows, jobs, mock(JobGateEventMessageSender.class),
                List.of(), List.of());
        return new GatedJobRunner(jobs, windows, service, mock(ServiceDeploymentHandler.class),
                updateHandler, mock(ServiceUndeploymentHandler.class), instances, versions, () -> jwt(), registry,
                List.of(), mock(OfferingDependencyChecker.class), mock(RequesterRights.class), Clock.systemUTC());
    }

    private ProductionWindowState openState() {
        return new ProductionWindowState(instance.getResourceId(), profileId, true, "open", null, null, 60, 60);
    }

    private ProductionWindows open() {
        var windows = mock(ProductionWindows.class);
        when(windows.stateOf(any(), any())).thenReturn(Optional.of(openState()));
        return windows;
    }

    private UUID storedJob(GatedJobState state, Instant deadline) {
        var job = new GatedServiceJob();
        job.setType(GatedJobType.UPDATE);
        job.setState(state);
        job.setResourceId(instance.getResourceId());
        job.setServiceInstanceId(instance.getId());
        job.setServiceOfferingVersionId(UUID.randomUUID());
        job.setRequestedBy("user-1");
        job.setServiceOptionValues(List.of(new org.eclipse.slm.service_management.features.service_offerings.api
                .serviceofferings.options.ServiceOptionValue("app|LIMIT", "7")));
        job.setProfileId(profileId);
        job.setDeadline(Date.from(deadline));
        return jobs.saveAndFlush(job).getId();
    }

    private GatedJobState stateOf(UUID jobId) {
        return jobs.findById(jobId).orElseThrow().getState();
    }

    @Test
    void waitingJobStartsAfterARestart() throws Exception {
        var jobId = storedJob(GatedJobState.WAITING, Instant.now().plusSeconds(3600));

        var restarted = newRunner(open());
        restarted.failInterruptedStarts();
        restarted.tick();
        restarted.tick();

        assertThat(stateOf(jobId)).isEqualTo(GatedJobState.STARTED);
        // the option values of the request survive the restart
        verify(updateHandler, times(1)).updateServiceInstance(any(), any(), any(), any(), any(), any(), any(),
                argThat(values -> values.size() == 1 && "app|LIMIT".equals(values.get(0).getServiceOptionId())
                        && "7".equals(values.get(0).getValue())));
    }

    @Test
    void jobWhoseDeadlinePassedDuringTheDowntimeTimesOut() {
        var jobId = storedJob(GatedJobState.WAITING, Instant.now().minusSeconds(60));

        newRunner(open()).tick();

        assertThat(stateOf(jobId)).isEqualTo(GatedJobState.TIMED_OUT);
        verifyNoInteractions(updateHandler);
    }

    @Test
    void jobInterruptedWhileStartingFailsAfterTheRestart() {
        var jobId = storedJob(GatedJobState.STARTING, Instant.now().plusSeconds(3600));

        var restarted = newRunner(open());
        restarted.failInterruptedStarts();
        restarted.tick();

        assertThat(stateOf(jobId)).isEqualTo(GatedJobState.FAILED);
        verifyNoInteractions(updateHandler);
    }

    @Test
    void twoRunnersStartAWaitingJobOnlyOnce() throws Exception {
        var jobId = storedJob(GatedJobState.WAITING, Instant.now().plusSeconds(3600));
        // both have loaded the waiting job before one of them claims it
        var bothLoaded = new CyclicBarrier(2);
        var windows = mock(ProductionWindows.class);
        when(windows.stateOf(any(), any())).thenAnswer(i -> {
            bothLoaded.await(20, TimeUnit.SECONDS);
            return Optional.of(openState());
        });

        var first = CompletableFuture.runAsync(newRunner(windows)::tick);
        var second = CompletableFuture.runAsync(newRunner(windows)::tick);
        CompletableFuture.allOf(first, second).get(60, TimeUnit.SECONDS);

        verify(windows, times(2)).stateOf(any(), any());
        verify(updateHandler, times(1)).updateServiceInstance(any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(stateOf(jobId)).isEqualTo(GatedJobState.STARTED);
    }
}
