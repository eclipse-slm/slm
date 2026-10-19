package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.jobs.messaging.CapabilityJobEventMessageSender;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilitiesConsulClient;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilitiesVaultClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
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

    @Autowired
    private CapabilityJobJpaRepository repository;

    @Autowired
    private CapabilityJobStateTransitionJpaRepository transitionRepository;

    private AnsibleJobSubmitter submitter;
    private SingleHostCapabilitiesConsulClient consulClient;
    private SingleHostCapabilitiesVaultClient vaultClient;
    private CapabilityJobServiceImpl service;
    private CapabilityJobEventHandler eventHandler;

    private DeploymentCapability capability;
    private UUID resourceId;
    private CapabilityService capabilityService;
    private UUID ansibleJobId;

    @BeforeEach
    void setUp() throws Exception {
        submitter = mock(AnsibleJobSubmitter.class);
        consulClient = mock(SingleHostCapabilitiesConsulClient.class);
        vaultClient = mock(SingleHostCapabilitiesVaultClient.class);
        var capabilitiesManager = mock(CapabilitiesManager.class);
        var resourcesManager = mock(ResourcesManager.class);

        var interceptor = new CapabilityJobStateMachineInterceptor(repository, transitionRepository,
                mock(CapabilityJobEventMessageSender.class));
        var executorFactory = new CapabilityJobExecutorFactory(submitter, consulClient, JOB_TIMEOUT_MINUTES);
        service = new CapabilityJobServiceImpl(resourcesManager, capabilitiesManager, executorFactory, repository,
                new CapabilityJobStateMachineFactory(interceptor), consulClient, vaultClient,
                mock(KeycloakAdminClient.class), JOB_TIMEOUT_MINUTES);
        eventHandler = new CapabilityJobEventHandler(repository, service, consulClient, vaultClient);

        capability = CapabilityJobTestData.capability();
        resourceId = UUID.randomUUID();
        capabilityService = CapabilityJobTestData.capabilityService(capability, resourceId, false);
        ansibleJobId = UUID.randomUUID();

        when(resourcesManager.getResourceByIdOrThrow(eq(resourceId), anyString()))
                .thenReturn(new BasicResource(resourceId, "host", "10.0.0.1"));
        when(capabilitiesManager.getCapabilityByIdOrThrow(capability.getId())).thenReturn(capability);
        when(consulClient.addSingleHostCapabilityToNode(eq(capability), eq(resourceId), any(), anyBoolean(), anyMap(), any()))
                .thenReturn(capabilityService);
        when(consulClient.getCapabilityServiceOfResourceByCapabilityId(capability.getId(), resourceId)).thenReturn(capabilityService);
        when(submitter.submit(anyString(), any(), any(), any(), anyMap(), anyMap(), any())).thenReturn(
                new AnsibleJobDTO(ansibleJobId, "user-1", AnsibleJobStatus.PENDING, null, null, null, null, null, null,
                        null, null, null, null, null, null, null, null));
    }

    @AfterEach
    void cleanUp() {
        repository.deleteAll();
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
        return new AnsibleJobEventMessage(ansibleJobId, status, new JobCorrelation("CAPABILITY_JOB", job.getId().toString()),
                status == AnsibleJobStatus.SUCCESSFUL ? null : AnsibleJobErrorCode.PLAYBOOK_FAILED, null, null);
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

        eventHandler.handle(event(job, AnsibleJobStatus.SUCCESSFUL));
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

        service.failStaleCapabilityJobs(Instant.now().plus(Duration.ofMinutes(JOB_TIMEOUT_MINUTES + 4)));
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.INSTALLING);

        service.failStaleCapabilityJobs(Instant.now().plus(Duration.ofMinutes(JOB_TIMEOUT_MINUTES + 6)));
        assertThat(reload(job).getState()).isEqualTo(CapabilityJobState.FAILED);
    }
}
