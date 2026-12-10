package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.messaging.CapabilityJobEventMessageSender;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.DeviceCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.exceptions.CapabilityNotFoundException;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.DeviceCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.device_capabilities.DeviceCapabilitiesVaultClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
 * Runs the real capability job state machine (factory and interceptor) with an in-memory job repository.
 */
class CapabilityJobServiceImplTest {

    private static final int JOB_TIMEOUT_MINUTES = 15;
    private static final int STALE_GRACE_MINUTES = 90;

    private final Map<UUID, CapabilityJob> jobs = new ConcurrentHashMap<>();

    private CapabilityJobJpaRepository repository;
    private AnsibleJobSubmitter submitter;
    private DeviceCapabilityServicePersistence persistence;
    private DeviceCapabilitiesVaultClient vaultClient;
    private CapabilitiesManager capabilitiesManager;
    private ResourcesManager resourcesManager;
    private CapabilityJobServiceImpl service;
    private MutableClock clock;

    private DeploymentCapability capability;
    private UUID resourceId;
    private DeviceCapabilityService capabilityService;
    private UUID ansibleJobId;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        repository = mock(CapabilityJobJpaRepository.class);
        when(repository.save(any(CapabilityJob.class))).thenAnswer(inv -> {
            CapabilityJob job = inv.getArgument(0);
            jobs.put(job.getId(), job);
            return job;
        });
        when(repository.findById(any())).thenAnswer(inv -> Optional.ofNullable(jobs.get((UUID) inv.getArgument(0))));
        when(repository.findAll()).thenAnswer(inv -> jobs.values().stream().toList());
        when(repository.findByResourceIdAndCapabilityId(any(), any())).thenAnswer(inv -> jobs.values().stream()
                .filter(j -> j.getResourceId().equals(inv.getArgument(0)) && j.getCapabilityId().equals(inv.getArgument(1)))
                .toList());
        when(repository.updateAnsibleJobId(any(), any())).thenAnswer(inv -> {
            var job = jobs.get((UUID) inv.getArgument(0));
            if (job == null) {
                return 0;
            }
            job.setAnsibleJobId(inv.getArgument(1));
            return 1;
        });
        when(repository.findByStateIn(any())).thenAnswer(inv -> jobs.values().stream()
                .filter(j -> ((Collection<CapabilityJobState>) inv.getArgument(0)).contains(j.getState()))
                .toList());

        submitter = mock(AnsibleJobSubmitter.class);
        persistence = mock(DeviceCapabilityServicePersistence.class);
        vaultClient = mock(DeviceCapabilitiesVaultClient.class);
        capabilitiesManager = mock(CapabilitiesManager.class);
        resourcesManager = mock(ResourcesManager.class);

        var interceptor = new CapabilityJobStateMachineInterceptor(repository, mock(CapabilityJobEventMessageSender.class));
        var stateMachineFactory = new CapabilityJobStateMachineFactory(interceptor);
        var executorFactory = new CapabilityJobExecutorFactory(submitter, persistence, JOB_TIMEOUT_MINUTES);
        clock = new MutableClock();
        service = new CapabilityJobServiceImpl(resourcesManager, capabilitiesManager, executorFactory, repository,
                stateMachineFactory, persistence, vaultClient, JOB_TIMEOUT_MINUTES, STALE_GRACE_MINUTES, clock);

        capability = CapabilityJobTestData.capability();
        resourceId = UUID.randomUUID();
        capabilityService = CapabilityJobTestData.capabilityService(capability, resourceId, false);
        ansibleJobId = UUID.randomUUID();

        when(resourcesManager.getResourceByIdOrThrow(eq(resourceId), any(UserContext.class)))
                .thenReturn(new BasicResource(resourceId, "host", "10.0.0.1"));
        when(capabilitiesManager.getCapabilityByIdOrThrow(capability.getId())).thenReturn(capability);
        when(capabilitiesManager.isCapabilityInstalledOnResource(resourceId, capability.getId())).thenReturn(false);
        when(persistence.addDeviceCapability(eq(capability), eq(resourceId), any(), anyBoolean(), anyMap(), any()))
                .thenReturn(capabilityService);
        when(persistence.getCapabilityServiceOfResourceByCapabilityId(capability.getId(), resourceId)).thenReturn(capabilityService);
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(ansibleJob());
    }

    private AnsibleJobDTO ansibleJob() {
        return new AnsibleJobDTO(ansibleJobId, "user-1", AnsibleJobStatus.PENDING, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null);
    }

    private CapabilityJob initJob() throws Exception {
        service.initCapabilityJob(CapabilityJobTestData.jwt(), resourceId, capability.getId(), false,
                new HashMap<>(Map.of("username", "u", "password", "p")), false, "/users/u");
        assertThat(jobs).hasSize(1);
        return jobs.values().iterator().next();
    }

    private CapabilityJob storedJob(CapabilityJobState state, Instant lastTransition) {
        var job = CapabilityJobTestData.job(resourceId, capability.getId(), state);
        if (lastTransition != null) {
            job.getStateTransitions().add(new CapabilityJobStateTransition(CapabilityJobState.CREATED, state,
                    Date.from(lastTransition), job));
        }
        job.setCreatedAt(Date.from(clock.instant().minus(Duration.ofDays(2))));
        jobs.put(job.getId(), job);
        return job;
    }

    @Nested
    class InstallPreconditions {

        private void init(UUID capabilityId) throws Exception {
            service.initCapabilityJob(CapabilityJobTestData.jwt(), resourceId, capabilityId, false,
                    new HashMap<>(), false, "/users/u");
        }

        private void assertNothingCreatedOrRemoved() throws Exception {
            verify(persistence, never()).addDeviceCapability(any(), any(), any(), anyBoolean(), anyMap(), any());
            verify(persistence, never()).removeDeviceCapability(any(), any());
            verify(vaultClient, never()).deleteDeviceCapabilityServiceSecrets(any());
            verify(submitter, never()).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
        }

        @Test
        void alreadyInstalledCapabilityIsRejectedWithoutTouchingTheInstallation() throws Exception {
            when(capabilitiesManager.isCapabilityInstalledOnResource(resourceId, capability.getId())).thenReturn(true);

            assertThatThrownBy(() -> init(capability.getId()))
                    .isInstanceOf(CapabilityAlreadyInstalledException.class)
                    .hasMessageContaining("already installed");
            assertThat(jobs).isEmpty();
            assertNothingCreatedOrRemoved();
        }

        @Test
        void uncompletedJobIsRejectedWithoutTouchingItsCapabilityService() throws Exception {
            var runningJob = storedJob(CapabilityJobState.INSTALLING, null);

            assertThatThrownBy(() -> init(capability.getId()))
                    .isInstanceOf(UncompletedCapabilityJobExistsException.class)
                    .hasMessageContaining(runningJob.getId().toString());
            assertThat(jobs).containsOnlyKeys(runningJob.getId());
            assertThat(runningJob.getState()).isEqualTo(CapabilityJobState.INSTALLING);
            assertNothingCreatedOrRemoved();
        }

        @Test
        void unknownCapabilityIsReportedAsNotFound() throws Exception {
            var unknownCapabilityId = UUID.randomUUID();
            when(capabilitiesManager.getCapabilityByIdOrThrow(unknownCapabilityId))
                    .thenThrow(new CapabilityNotFoundException(unknownCapabilityId));

            assertThatThrownBy(() -> init(unknownCapabilityId)).isInstanceOf(CapabilityNotFoundException.class);
            assertNothingCreatedOrRemoved();
        }
    }

    @Nested
    class Install {

        @Test
        void submittedJobLeavesCapabilityJobInstallingWithAnsibleJobId() throws Exception {
            var job = initJob();

            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);
            assertThat(job.getAnsibleJobId()).isEqualTo(ansibleJobId);
        }

        @Test
        void rejectedSubmissionFailsJobWithSanitizedLogMessage() throws Exception {
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                    .thenThrow(new AnsibleJobRejectedException(404, AnsibleJobErrorCode.RESOURCE_NOT_FOUND));

            var job = initJob();

            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
            assertThat(String.join("\n", job.getLogMessages()))
                    .contains("HTTP 404").contains("RESOURCE_NOT_FOUND")
                    .doesNotContain(CapabilityJobTestData.USER_TOKEN);
            // FAILED cleans the capability service up
            verify(vaultClient).deleteDeviceCapabilityServiceSecrets(capabilityService.getServiceId());
            verify(persistence).removeDeviceCapability(capability, resourceId);
        }

        @Test
        void unknownOutcomeKeepsJobInstallingAndLogsMessage() throws Exception {
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                    .thenThrow(new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));

            var job = initJob();

            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);
            assertThat(job.getLogMessages()).anySatisfy(m -> assertThat(m).contains("Outcome unknown, waiting for job event"));
            verify(submitter, times(1)).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
            verify(vaultClient, never()).deleteDeviceCapabilityServiceSecrets(any());
        }

        @Test
        void completedInstallMarksCapabilityServiceReady() throws Exception {
            var job = initJob();

            service.onCapabilityInstalled(job, capabilityService);

            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLED);
            assertThat(capabilityService.getStatus()).isEqualTo(CapabilityServiceStatus.READY);
        }

        @Test
        void errorFromJobEventFailsJobAndLogsMessage() throws Exception {
            var job = initJob();

            service.onError(job, null, new CapabilityJobRuntimeException("Ansible job finished with status FAILED"));

            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
            assertThat(job.getLogMessages()).anySatisfy(m -> assertThat(m).contains("finished with status FAILED"));
        }
    }

    @Nested
    class Uninstall {

        @Test
        void rejectedSubmissionFailsJob() throws Exception {
            var job = storedJob(CapabilityJobState.INSTALLED, Instant.now());
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                    .thenThrow(new AnsibleJobRejectedException(400, AnsibleJobErrorCode.INVALID_REQUEST));

            service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId());

            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
            assertThat(String.join("\n", job.getLogMessages())).contains("HTTP 400");
        }

        @Test
        void submittedJobLeavesCapabilityJobUninstalling() throws Exception {
            var job = storedJob(CapabilityJobState.INSTALLED, Instant.now());

            service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId());

            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLING);
            assertThat(job.getAnsibleJobId()).isEqualTo(ansibleJobId);
            assertThat(capabilityService.getStatus()).isEqualTo(CapabilityServiceStatus.UNINSTALL);
        }

        @Test
        void managedCapabilityIsRemovedAndUninstallCompleted() throws Exception {
            var managedCapabilityService = CapabilityJobTestData.capabilityService(capability, resourceId, true);
            when(persistence.getCapabilityServiceOfResourceByCapabilityId(capability.getId(), resourceId))
                    .thenReturn(managedCapabilityService);
            var job = storedJob(CapabilityJobState.INSTALLED, Instant.now());

            service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId());

            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLED);
            verify(persistence, org.mockito.Mockito.atLeastOnce()).removeDeviceCapability(capability, resourceId);
            verify(vaultClient, org.mockito.Mockito.atLeastOnce()).deleteDeviceCapabilityServiceSecrets(managedCapabilityService.getServiceId());
            verify(submitter, never()).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
        }

        @Test
        void uninstallAfterFailedInstallWithoutCapabilityServiceIsReportedAsNotFound() {
            var job = storedJob(CapabilityJobState.FAILED, Instant.now());
            when(persistence.getCapabilityServiceOfResourceByCapabilityId(capability.getId(), resourceId)).thenReturn(null);

            assertThatThrownBy(() -> service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId()))
                    .isInstanceOf(CapabilityNotInstalledException.class)
                    .hasMessageContaining(job.getId().toString())
                    .hasMessageContaining("FAILED");
            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
            verify(submitter, never()).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
        }

        @Test
        void uninstallAfterFailedInstallRemovesLeftOverCapabilityService() throws Exception {
            var job = storedJob(CapabilityJobState.FAILED, Instant.now());

            service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId());

            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
            verify(persistence).removeDeviceCapability(capability, resourceId);
            verify(vaultClient).deleteDeviceCapabilityServiceSecrets(capabilityService.getServiceId());
            verify(submitter, never()).submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any());
        }

        @Test
        void uninstallWithoutAccessToTheResourceRemovesNothing() {
            storedJob(CapabilityJobState.FAILED, Instant.now());
            when(resourcesManager.getResourceByIdOrThrow(eq(resourceId), any(UserContext.class)))
                    .thenThrow(new IllegalStateException("no access"));

            assertThatThrownBy(() -> service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId()))
                    .isInstanceOf(IllegalStateException.class);
            verify(persistence, never()).removeDeviceCapability(any(), any());
            verify(vaultClient, never()).deleteDeviceCapabilityServiceSecrets(any());
        }

        @Test
        void unknownOutcomeKeepsJobUninstalling() throws Exception {
            var job = storedJob(CapabilityJobState.INSTALLED, Instant.now());
            when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any()))
                    .thenThrow(new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true));

            service.uninstallCapability(CapabilityJobTestData.jwt(), resourceId, capability.getId());

            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLING);
            assertThat(job.getLogMessages()).anySatisfy(m -> assertThat(m).contains("Outcome unknown, waiting for job event"));
        }
    }

    @Nested
    class ResourceClientCleanup {

        private ResourceClientCredentialsIssuer issuer;

        @BeforeEach
        void setUpIssuer() {
            issuer = mock(ResourceClientCredentialsIssuer.class);
            service.setResourceClientCredentialsIssuer(issuer);
        }

        private void requestClientCredentials(DeploymentCapability deploymentCapability) {
            ((AnsibleAction) deploymentCapability.getActions().get(ActionType.INSTALL)).setIssueResourceClientCredentials(true);
        }

        @Test
        void completedUninstallOfCapabilityWithFlagDeletesTheClient() {
            requestClientCredentials(capability);
            var job = storedJob(CapabilityJobState.UNINSTALLING, Instant.now());

            service.onCapabilityUninstalled(job, null);

            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLED);
            verify(issuer).deleteClient(resourceId);
        }

        @Test
        void completedUninstallOfCapabilityWithoutFlagKeepsTheClient() {
            var job = storedJob(CapabilityJobState.UNINSTALLING, Instant.now());

            service.onCapabilityUninstalled(job, null);

            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLED);
            verify(issuer, never()).deleteClient(any());
        }

        @Test
        void clientIsKeptWhileAnotherInstalledCapabilityOfTheResourceUsesIt() {
            requestClientCredentials(capability);
            var other = CapabilityJobTestData.capability();
            requestClientCredentials(other);
            when(persistence.getDeviceCapabilityServicesOfResource(resourceId))
                    .thenReturn(java.util.List.of(CapabilityJobTestData.capabilityService(other, resourceId, false)));
            var job = storedJob(CapabilityJobState.UNINSTALLING, Instant.now());

            service.onCapabilityUninstalled(job, null);

            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLED);
            verify(issuer, never()).deleteClient(any());
        }

        @Test
        void failedUninstallKeepsTheClient() {
            requestClientCredentials(capability);
            var job = storedJob(CapabilityJobState.UNINSTALLING, Instant.now());

            service.onError(job, null, new CapabilityJobRuntimeException("Ansible job finished with status FAILED"));

            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
            verify(issuer, never()).deleteClient(any());
        }
    }

    @Nested
    class StaleJobSweeper {

        private static final int DEFAULT_CUTOFF_MINUTES = JOB_TIMEOUT_MINUTES + STALE_GRACE_MINUTES;

        private AnsibleAction action(ActionType actionType) {
            return (AnsibleAction) capability.getActions().get(actionType);
        }

        /** Job that entered {@code state} at the current clock time. */
        private CapabilityJob runningJob(CapabilityJobState state) {
            return storedJob(state, clock.instant());
        }

        private void sweepAfter(Duration duration) {
            clock.advance(duration);
            service.failStaleCapabilityJobs();
        }

        @Test
        void failsInstallingJobOlderThanTimeoutPlusGrace() {
            var stale = runningJob(CapabilityJobState.INSTALLING);

            sweepAfter(Duration.ofMinutes(DEFAULT_CUTOFF_MINUTES + 1));

            assertThat(stale.getState()).isEqualTo(CapabilityJobState.FAILED);
            assertThat(stale.getLogMessages()).anySatisfy(m -> assertThat(m).contains("No result")
                    .contains(DEFAULT_CUTOFF_MINUTES + " minutes"));
        }

        @Test
        void failsUninstallingJobOlderThanTimeoutPlusGrace() {
            var stale = runningJob(CapabilityJobState.UNINSTALLING);

            sweepAfter(Duration.ofMinutes(DEFAULT_CUTOFF_MINUTES + 1));

            assertThat(stale.getState()).isEqualTo(CapabilityJobState.FAILED);
        }

        @Test
        void defaultTimeoutJobIsFailedExactlyAtDefaultTimeoutPlusGrace() {
            var job = runningJob(CapabilityJobState.INSTALLING);

            sweepAfter(Duration.ofMinutes(DEFAULT_CUTOFF_MINUTES - 1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);
            assertThat(job.getLogMessages()).isEmpty();

            sweepAfter(Duration.ofMinutes(1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
        }

        @Test
        void installWithLongActionTimeoutSurvivesTheDefaultCutoff() {
            action(ActionType.INSTALL).setTimeoutMinutes(240);
            var job = runningJob(CapabilityJobState.INSTALLING);

            sweepAfter(Duration.ofMinutes(100));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);

            // far beyond default timeout + grace, still within 240 + 90
            sweepAfter(Duration.ofMinutes(200));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);
            assertThat(job.getLogMessages()).isEmpty();
            verify(vaultClient, never()).deleteDeviceCapabilityServiceSecrets(any());

            sweepAfter(Duration.ofMinutes(30));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
            assertThat(job.getLogMessages()).anySatisfy(m -> assertThat(m).contains("330 minutes"));
        }

        @Test
        void installWithShortActionTimeoutIsFailedBeforeTheDefaultCutoff() {
            action(ActionType.INSTALL).setTimeoutMinutes(5);
            var job = runningJob(CapabilityJobState.INSTALLING);

            sweepAfter(Duration.ofMinutes(5 + STALE_GRACE_MINUTES - 1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);

            sweepAfter(Duration.ofMinutes(1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
        }

        @Test
        void uninstallUsesTheUninstallActionTimeout() {
            action(ActionType.INSTALL).setTimeoutMinutes(240);
            action(ActionType.UNINSTALL).setTimeoutMinutes(60);
            var job = runningJob(CapabilityJobState.UNINSTALLING);

            sweepAfter(Duration.ofMinutes(60 + STALE_GRACE_MINUTES - 1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLING);

            // well within the install timeout + grace
            sweepAfter(Duration.ofMinutes(1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
        }

        @Test
        void uninstallWithLongUninstallActionTimeoutSurvivesTheDefaultCutoff() {
            action(ActionType.UNINSTALL).setTimeoutMinutes(240);
            var job = runningJob(CapabilityJobState.UNINSTALLING);

            sweepAfter(Duration.ofMinutes(300));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLING);

            sweepAfter(Duration.ofMinutes(30));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
        }

        @Test
        void deletedCapabilityFallsBackToTheDefaultTimeout() {
            action(ActionType.INSTALL).setTimeoutMinutes(240);
            when(capabilitiesManager.getCapabilityByIdOrThrow(capability.getId()))
                    .thenThrow(new CapabilityNotFoundException(capability.getId()));
            var job = runningJob(CapabilityJobState.INSTALLING);

            sweepAfter(Duration.ofMinutes(DEFAULT_CUTOFF_MINUTES - 1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.INSTALLING);

            sweepAfter(Duration.ofMinutes(1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
        }

        @Test
        void missingActionFallsBackToTheDefaultTimeout() {
            action(ActionType.INSTALL).setTimeoutMinutes(240);
            capability.getActions().remove(ActionType.UNINSTALL);
            var job = runningJob(CapabilityJobState.UNINSTALLING);

            sweepAfter(Duration.ofMinutes(DEFAULT_CUTOFF_MINUTES - 1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLING);

            sweepAfter(Duration.ofMinutes(1));
            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
        }

        @Test
        void eachJobUsesTheTimeoutOfItsOwnCapability() {
            action(ActionType.INSTALL).setTimeoutMinutes(240);
            var longJob = runningJob(CapabilityJobState.INSTALLING);
            var otherCapability = CapabilityJobTestData.capability();
            when(capabilitiesManager.getCapabilityByIdOrThrow(otherCapability.getId())).thenReturn(otherCapability);
            var defaultJob = CapabilityJobTestData.job(resourceId, otherCapability.getId(), CapabilityJobState.INSTALLING);
            defaultJob.getStateTransitions().add(new CapabilityJobStateTransition(CapabilityJobState.CREATED,
                    CapabilityJobState.INSTALLING, Date.from(clock.instant()), defaultJob));
            defaultJob.setCreatedAt(Date.from(clock.instant()));
            jobs.put(defaultJob.getId(), defaultJob);

            sweepAfter(Duration.ofMinutes(DEFAULT_CUTOFF_MINUTES));

            assertThat(longJob.getState()).isEqualTo(CapabilityJobState.INSTALLING);
            assertThat(defaultJob.getState()).isEqualTo(CapabilityJobState.FAILED);
        }

        @Test
        void usesLastTransitionIntoCurrentStateNotCreationTime() {
            // created two days ago (see storedJob), entered UNINSTALLING just now
            var now = clock.instant();
            var job = storedJob(CapabilityJobState.UNINSTALLING, now.minus(Duration.ofMinutes(1)));
            job.getStateTransitions().add(0, new CapabilityJobStateTransition(CapabilityJobState.CREATED,
                    CapabilityJobState.INSTALLING, Date.from(now.minus(Duration.ofDays(1))), job));

            service.failStaleCapabilityJobs();

            assertThat(job.getState()).isEqualTo(CapabilityJobState.UNINSTALLING);
        }

        @Test
        void fallsBackToCreationTimeWithoutTransitions() {
            var job = storedJob(CapabilityJobState.INSTALLING, null);

            service.failStaleCapabilityJobs();

            assertThat(job.getState()).isEqualTo(CapabilityJobState.FAILED);
        }

        @Test
        void ignoresStableJobs() {
            var installed = storedJob(CapabilityJobState.INSTALLED, clock.instant().minus(Duration.ofDays(1)));

            service.failStaleCapabilityJobs();

            assertThat(installed.getState()).isEqualTo(CapabilityJobState.INSTALLED);
        }

        @Test
        void negativeGracePeriodIsRejected() {
            assertThatThrownBy(() -> new CapabilityJobServiceImpl(resourcesManager, capabilitiesManager, null,
                    repository, null, persistence, vaultClient, JOB_TIMEOUT_MINUTES, -1, clock))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("stale-grace-minutes");
        }
    }

    @Test
    void restartFailsOnlyCreatedJobs() {
        var created = storedJob(CapabilityJobState.CREATED, null);
        var installing = storedJob(CapabilityJobState.INSTALLING, Instant.now());
        var uninstalling = storedJob(CapabilityJobState.UNINSTALLING, Instant.now());
        var installed = storedJob(CapabilityJobState.INSTALLED, Instant.now());

        service.init();

        assertThat(created.getState()).isEqualTo(CapabilityJobState.FAILED);
        assertThat(created.getLogMessages()).anySatisfy(m -> assertThat(m).contains("CREATED during system restart"));
        assertThat(installing.getState()).isEqualTo(CapabilityJobState.INSTALLING);
        assertThat(uninstalling.getState()).isEqualTo(CapabilityJobState.UNINSTALLING);
        assertThat(installed.getState()).isEqualTo(CapabilityJobState.INSTALLED);
    }
}
