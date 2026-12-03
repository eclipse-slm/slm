package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.jobs.messaging.CapabilityJobEventMessageSender;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.SingleHostCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilitiesVaultClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Capability job flows against the real JPA repositories (MariaDB testcontainer): the state, the ansible job id and
 * the log messages must be persisted, also when the job state changes from within a state entry action.
 */
@DataJpaTest
@ActiveProfiles("test")
@EnableAutoConfiguration
@ContextConfiguration(classes = {CapabilityJobJpaRepository.class, CapabilityJobStateTransitionJpaRepository.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CapabilityJobServiceImplJpaTest {

    private static final int JOB_TIMEOUT_MINUTES = 15;
    private static final int STALE_GRACE_MINUTES = 90;
    private static final String INSTALL = CapabilityJobExecutor.CORRELATION_TYPE_INSTALL;
    private static final String UNINSTALL = CapabilityJobExecutor.CORRELATION_TYPE_UNINSTALL;

    @Autowired
    private CapabilityJobJpaRepository jpaRepository;

    /** Decorator of {@link #jpaRepository} that can inject concurrent modifications (see {@link RacingRepository}). */
    private RacingRepository racing;
    private CapabilityJobJpaRepository repository;

    private AnsibleJobSubmitter submitter;
    private SingleHostCapabilityServicePersistence persistence;
    private SingleHostCapabilitiesVaultClient vaultClient;
    private CapabilityJobServiceImpl service;
    private MutableClock clock;
    private CapabilityJobEventHandler eventHandler;

    private DeploymentCapability capability;
    private UUID resourceId;
    private SingleHostCapabilityService capabilityService;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() throws Exception {
        racing = new RacingRepository(jpaRepository);
        repository = racing.proxy();
        submitter = mock(AnsibleJobSubmitter.class);
        persistence = mock(SingleHostCapabilityServicePersistence.class);
        vaultClient = mock(SingleHostCapabilitiesVaultClient.class);
        var capabilitiesManager = mock(CapabilitiesManager.class);
        clock = new MutableClock();
        var resourcesManager = mock(ResourcesManager.class);

        var interceptor = new CapabilityJobStateMachineInterceptor(repository, mock(CapabilityJobEventMessageSender.class));
        var executorFactory = new CapabilityJobExecutorFactory(submitter, persistence, JOB_TIMEOUT_MINUTES);
        service = new CapabilityJobServiceImpl(resourcesManager, capabilitiesManager, executorFactory, repository,
                new CapabilityJobStateMachineFactory(interceptor), persistence, vaultClient, JOB_TIMEOUT_MINUTES,
                STALE_GRACE_MINUTES, clock);
        eventHandler = new CapabilityJobEventHandler(repository, service, persistence, mock(PrometheusTargetRegistrar.class));

        capability = CapabilityJobTestData.capability();
        resourceId = UUID.randomUUID();
        capabilityService = CapabilityJobTestData.capabilityService(capability, resourceId, false);
        ansibleJobId = UUID.randomUUID();

        when(resourcesManager.getResourceByIdOrThrow(eq(resourceId), any(UserContext.class)))
                .thenReturn(new BasicResource(resourceId, "host", "10.0.0.1"));
        when(capabilitiesManager.getCapabilityByIdOrThrow(capability.getId())).thenReturn(capability);
        when(persistence.addSingleHostCapability(eq(capability), eq(resourceId), any(), anyBoolean(), anyMap(), any()))
                .thenReturn(capabilityService);
        when(persistence.getCapabilityServiceOfResourceByCapabilityId(capability.getId(), resourceId)).thenReturn(capabilityService);
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(
                new AnsibleJobDTO(ansibleJobId, "user-1", AnsibleJobStatus.PENDING, null, null, null, null, null, null,
                        null, null, null, null, null, null, null, null));
    }

    @AfterEach
    void cleanUp() {
        jpaRepository.deleteAll();
    }

    private CapabilityJob initJob() throws Exception {
        service.initCapabilityJob(CapabilityJobTestData.jwt(), resourceId, capability.getId(), false,
                new HashMap<>(Map.of("username", "u")), false, "/users/u");
        var jobs = repository.findByResourceIdAndCapabilityId(resourceId, capability.getId());
        assertThat(jobs).hasSize(1);
        return jobs.get(0);
    }

    private CapabilityJob reload(CapabilityJob job) {
        return repository.findById(job.getId()).orElseThrow();
    }

    private AnsibleJobEventMessage event(CapabilityJob job, AnsibleJobStatus status) {
        return event(job, INSTALL, ansibleJobId, status);
    }

    private static AnsibleJobEventMessage event(CapabilityJob job, String type, UUID ansibleJobId, AnsibleJobStatus status) {
        return new AnsibleJobEventMessage(ansibleJobId, status, new JobCorrelation(type, job.getId().toString()),
                status == AnsibleJobStatus.SUCCESSFUL ? null : AnsibleJobErrorCode.PLAYBOOK_FAILED, null, null);
    }

    private static AnsibleJobDTO ansibleJob(UUID id) {
        return new AnsibleJobDTO(id, "user-1", AnsibleJobStatus.PENDING, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null);
    }

    /** Installs and completes the install, then prepares the submitter to return {@code uninstallJobId}. */
    private CapabilityJob installedJob(UUID uninstallJobId) throws Exception {
        var job = initJob();
        eventHandler.handle(event(job, AnsibleJobStatus.SUCCESSFUL));
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLED);
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(ansibleJob(uninstallJobId));
        return job;
    }

    /** Changes the persisted job like a concurrent writer would (new entity version). */
    private void modifyConcurrently(UUID jobId, String logMessage) throws InterruptedException {
        var writer = new Thread(() -> {
            var job = jpaRepository.findById(jobId).orElseThrow();
            job.addLogMessage(logMessage);
            jpaRepository.save(job);
        });
        writer.start();
        writer.join();
    }

    @Test
    void submittedInstallIsPersistedWithAnsibleJobId() throws Exception {
        var job = initJob();

        assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);
        assertThat(job.getAnsibleJobId()).isEqualTo(ansibleJobId);
    }

    @Test
    void rejectedInstallIsPersistedAsFailedWithLogMessage() throws Exception {
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(404, AnsibleJobErrorCode.RESOURCE_NOT_FOUND));

        var job = initJob();

        assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
        assertThat(String.join("\n", job.getLogMessages())).contains("HTTP 404");
    }

    @Test
    void unknownOutcomeIsPersistedAsInstallingWithLogMessage() throws Exception {
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                .thenThrow(new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));

        var job = initJob();

        assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);
        assertThat(job.getAnsibleJobId()).isNull();
        assertThat(job.getLogMessages()).anySatisfy(m -> assertThat(m).contains("Outcome unknown, waiting for job event"));
    }

    @Test
    void installAndUninstallCompleteThroughJobEvents() throws Exception {
        var job = initJob();

        eventHandler.handle(event(job, AnsibleJobStatus.SUCCESSFUL));
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLED);
        // duplicate event
        eventHandler.handle(event(job, AnsibleJobStatus.SUCCESSFUL));
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLED);

        ansibleJobId = UUID.randomUUID();
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(
                new AnsibleJobDTO(ansibleJobId, "user-1", AnsibleJobStatus.PENDING, null, null, null, null, null, null,
                        null, null, null, null, null, null, null, null));
        service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId());
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.UNINSTALLING);
        assertThat(reload(job).getAnsibleJobId()).isEqualTo(ansibleJobId);

        eventHandler.handle(event(job, UNINSTALL, ansibleJobId, AnsibleJobStatus.SUCCESSFUL));
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.UNINSTALLED);
    }

    @Test
    void failedJobEventIsPersistedAsFailedWithLogMessage() throws Exception {
        var job = initJob();

        eventHandler.handle(event(job, AnsibleJobStatus.FAILED));

        var failed = reload(job);
        assertThat(failed.getState()).isEqualTo(CapabilityJobState.FAILED);
        assertThat(failed.getLogMessages()).anySatisfy(m -> assertThat(m).contains("FAILED").contains("PLAYBOOK_FAILED"));
    }

    @Test
    void staleJobIsFailedUsingPersistedTransitionTime() throws Exception {
        var job = initJob();

        clock.advance(Duration.ofMinutes(JOB_TIMEOUT_MINUTES + STALE_GRACE_MINUTES - 1));
        service.failStaleCapabilityJobs();
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLING);

        clock.advance(Duration.ofMinutes(2));
        service.failStaleCapabilityJobs();
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.FAILED);
    }

    @Test
    void staleCheckUsesTheActionTimeoutOfThePersistedJob() throws Exception {
        ((AnsibleAction) capability.getActions().get(ActionType.INSTALL)).setTimeoutMinutes(240);
        var job = initJob();

        clock.advance(Duration.ofMinutes(300));
        service.failStaleCapabilityJobs();
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLING);
        verify(vaultClient, never()).deleteSingleHostCapabilityServiceSecrets(any());

        clock.advance(Duration.ofMinutes(31));
        service.failStaleCapabilityJobs();
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.FAILED);
    }

    @Nested
    class NoTearDownOfCompletedJobs {

        @Test
        void errorWithOutdatedJobAfterSuccessKeepsJobInstalled() throws Exception {
            var job = initJob();
            var outdatedInstallingJob = reload(job);
            eventHandler.handle(event(job, AnsibleJobStatus.SUCCESSFUL));

            service.onError(outdatedInstallingJob, null, new CapabilityJobRuntimeException(job.getId(), "late error"));

            assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLED);
            verify(vaultClient, never()).deleteSingleHostCapabilityServiceSecrets(any());
        }

        @Test
        void lateFailureEventAfterSuccessKeepsJobInstalled() throws Exception {
            var job = initJob();
            eventHandler.handle(event(job, AnsibleJobStatus.SUCCESSFUL));

            eventHandler.handle(event(job, AnsibleJobStatus.FAILED));

            assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLED);
            verify(vaultClient, never()).deleteSingleHostCapabilityServiceSecrets(any());
        }

        @Test
        void sweeperRacingSuccessKeepsJobInstalled() throws Exception {
            var job = initJob();
            // the success event is processed after the sweeper read the running jobs
            racing.afterFindByStateIn(() -> eventHandler.handle(event(job, AnsibleJobStatus.SUCCESSFUL)));

            clock.advance(Duration.ofMinutes(JOB_TIMEOUT_MINUTES + STALE_GRACE_MINUTES + 1));
            service.failStaleCapabilityJobs();

            assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLED);
            verify(vaultClient, never()).deleteSingleHostCapabilityServiceSecrets(any());
        }

        @Test
        void duplicateFailureEventFailsJobOnce() throws Exception {
            var job = initJob();

            eventHandler.handle(event(job, AnsibleJobStatus.FAILED));
            eventHandler.handle(event(job, AnsibleJobStatus.FAILED));

            var failed = reload(job);
            assertThat(failed.getState()).isEqualTo(CapabilityJobState.FAILED);
            assertThat(failed.getLogMessages()).filteredOn(m -> m.contains("PLAYBOOK_FAILED")).hasSize(1);
            verify(vaultClient, times(1)).deleteSingleHostCapabilityServiceSecrets(capabilityService.getServiceId());
        }
    }

    @Nested
    class PhaseCorrelation {

        @Test
        void uninstallClearsAnsibleJobIdBeforeSubmitting() throws Exception {
            var uninstallJobId = UUID.randomUUID();
            var job = installedJob(uninstallJobId);
            var persistedDuringSubmit = new java.util.concurrent.atomic.AtomicReference<CapabilityJob>();
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenAnswer(inv -> {
                persistedDuringSubmit.set(reload(job));
                return ansibleJob(uninstallJobId);
            });

            service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId());

            assertThat(persistedDuringSubmit.get().getState()).isEqualTo(CapabilityJobState.UNINSTALLING);
            assertThat(persistedDuringSubmit.get().getAnsibleJobId()).isNull();
            assertThat(reload(job).getAnsibleJobId()).isEqualTo(uninstallJobId);
        }

        @Test
        void redeliveredInstallEventDuringUninstallSubmitIsIgnored() throws Exception {
            var uninstallJobId = UUID.randomUUID();
            var job = installedJob(uninstallJobId);
            var installEvent = event(job, AnsibleJobStatus.SUCCESSFUL);
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenAnswer(inv -> {
                eventHandler.handle(installEvent);
                return ansibleJob(uninstallJobId);
            });

            service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId());

            var uninstalling = reload(job);
            assertThat(uninstalling.getState()).isEqualTo(CapabilityJobState.UNINSTALLING);
            assertThat(uninstalling.getAnsibleJobId()).isEqualTo(uninstallJobId);
        }

        @Test
        void fastUninstallEventInsideSubmitWindowIsAccepted() throws Exception {
            var uninstallJobId = UUID.randomUUID();
            var job = installedJob(uninstallJobId);
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenAnswer(inv -> {
                eventHandler.handle(event(job, UNINSTALL, uninstallJobId, AnsibleJobStatus.SUCCESSFUL));
                return ansibleJob(uninstallJobId);
            });

            service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId());

            assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.UNINSTALLED);
        }

        @Test
        void installEventAfterUnknownOutcomeCompletesInstall() throws Exception {
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                    .thenThrow(new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));
            var job = initJob();

            eventHandler.handle(event(job, INSTALL, UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL));

            assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLED);
        }

        @Test
        void uninstallEventWhileInstallingIsIgnored() throws Exception {
            var job = initJob();

            eventHandler.handle(event(job, UNINSTALL, ansibleJobId, AnsibleJobStatus.FAILED));

            assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLING);
        }
    }

    @Nested
    class ConcurrentModification {

        @Test
        void concurrentWriteDuringSubmitKeepsJobRunningAndMergesLogMessages() throws Exception {
            var concurrentJobId = new java.util.concurrent.atomic.AtomicReference<UUID>();
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenAnswer(inv -> {
                var job = repository.findByResourceIdAndCapabilityId(resourceId, capability.getId()).get(0);
                concurrentJobId.set(job.getId());
                modifyConcurrently(job.getId(), "concurrent message");
                throw new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true);
            });

            var job = initJob();

            assertThat(job.getId()).isEqualTo(concurrentJobId.get());
            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);
            assertThat(job.getLogMessages()).contains("concurrent message")
                    .anySatisfy(m -> assertThat(m).contains("Outcome unknown, waiting for job event"));
        }

        @Test
        void concurrentWriteDuringSubmitKeepsAnsibleJobId() throws Exception {
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenAnswer(inv -> {
                var job = repository.findByResourceIdAndCapabilityId(resourceId, capability.getId()).get(0);
                modifyConcurrently(job.getId(), "concurrent message");
                return ansibleJob(ansibleJobId);
            });

            var job = initJob();

            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);
            assertThat(job.getAnsibleJobId()).isEqualTo(ansibleJobId);
            assertThat(job.getLogMessages()).contains("concurrent message");
        }

        @Test
        void transitionIsRetriedAfterConcurrentModification() throws Exception {
            var job = initJob();
            // 1st read: the handler checks the event; 2nd read: reload right before the INSTALL_COMPLETED transition.
            // The job changes right after the 2nd read, so the first transition attempt hits a newer entity version.
            var reads = new java.util.concurrent.atomic.AtomicInteger();
            racing.afterEveryFindById(loaded -> {
                if (reads.incrementAndGet() == 2) {
                    modifyConcurrently(loaded.getId(), "concurrent message");
                }
            });

            eventHandler.handle(event(job, AnsibleJobStatus.SUCCESSFUL));

            var installed = reload(job);
            assertThat(installed.getState()).isEqualTo(CapabilityJobState.INSTALLED);
            assertThat(installed.getLogMessages()).contains("concurrent message");
        }
    }

    @Test
    void forcedInitFailsUncompletedJobAndStartsNewOne() throws Exception {
        var oldJob = initJob();
        var newAnsibleJobId = UUID.randomUUID();
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(ansibleJob(newAnsibleJobId));

        service.initCapabilityJob(CapabilityJobTestData.jwt(), resourceId, capability.getId(), false,
                new HashMap<>(Map.of("username", "u")), true, "/users/u");

        var failed = reload(oldJob);
        assertThat(failed.getState()).isEqualTo(CapabilityJobState.FAILED);
        assertThat(failed.getLogMessages()).anySatisfy(m -> assertThat(m).contains("forced"));
        var jobs = repository.findByResourceIdAndCapabilityId(resourceId, capability.getId());
        assertThat(jobs).hasSize(2).anySatisfy(j -> {
            assertThat(j.getState()).isEqualTo(CapabilityJobState.INSTALLING);
            assertThat(j.getAnsibleJobId()).isEqualTo(newAnsibleJobId);
        });
    }

    @Test
    void restartKeepsInstallingJobAndFailsCreatedJob() throws Exception {
        var installing = initJob();
        var created = jpaRepository.save(new CapabilityJob(UUID.randomUUID(), resourceId, UUID.randomUUID(), false));

        service.init();

        assertThat(reload(installing).getState()).isEqualTo(CapabilityJobState.INSTALLING);
        assertThat(reload(created).getState()).isEqualTo(CapabilityJobState.FAILED);
        assertThat(reload(created).getLogMessages()).anySatisfy(m -> assertThat(m).contains("restart"));
    }

    @Test
    void sweeperReadsRunningJobsWithTransitionsInOneQuery() throws Exception {
        var job = initJob();

        var running = jpaRepository.findByStateIn(java.util.EnumSet.of(CapabilityJobState.INSTALLING));

        assertThat(running).extracting(CapabilityJob::getId).containsExactly(job.getId());
        assertThat(running.get(0).getStateTransitions()).isNotEmpty();
    }
}
