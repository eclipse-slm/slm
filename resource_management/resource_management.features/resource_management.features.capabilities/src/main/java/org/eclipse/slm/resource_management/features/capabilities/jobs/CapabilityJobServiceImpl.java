package org.eclipse.slm.resource_management.features.capabilities.jobs;

import jakarta.annotation.PostConstruct;

import org.eclipse.slm.common.consul.model.exceptions.ConsulLoginFailedException;
import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.model.exceptions.EventNotAcceptedException;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.resources.ResourceDTO;
import org.eclipse.slm.resource_management.common.resources.ResourceEventInternalListener;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.exceptions.CapabilityRuntimeException;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilitiesConsulClient;
import org.eclipse.slm.resource_management.features.capabilities.persistence.SingleHostCapabilitiesVaultClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.statemachine.StateMachine;
import org.springframework.statemachine.StateMachineEventResult;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class CapabilityJobServiceImpl implements CapabilityJobService, CapabilityJobStateMachineListener, CapabilityJobExecutorListener, ResourceEventInternalListener {

    private final static Logger LOG = LoggerFactory.getLogger(CapabilityJobServiceImpl.class);

    private final ResourcesManager resourcesManager;

    private final CapabilitiesManager capabilitiesService;

    private final CapabilityJobExecutorFactory capabilityJobExecutorFactory;

    private final CapabilityJobJpaRepository capabilityJobJpaRepository;

    private final CapabilityJobStateMachineFactory capabilityJobStateMachineFactory;

    private final SingleHostCapabilitiesConsulClient singleHostCapabilitiesConsulClient;

    private final SingleHostCapabilitiesVaultClient singleHostCapabilitiesVaultClient;

    private final KeycloakAdminClient keycloakAdminClient;

    /** Grace period on top of the job timeout before a job without result is failed (see {@link #failStaleCapabilityJobs()}). */
    static final Duration STALE_JOB_GRACE_PERIOD = Duration.ofMinutes(5);

    private static final EnumSet<CapabilityJobState> RUNNING_STATES =
            EnumSet.of(CapabilityJobState.INSTALLING, CapabilityJobState.UNINSTALLING);

    /** User token for starting the job; only needed until the job has been submitted. */
    private final Map<UUID, JwtAuthenticationToken> capabilityJobIdToJwtAuthToken = new ConcurrentHashMap<>();

    private final int jobTimeoutInMinutes;

    public CapabilityJobServiceImpl(ResourcesManager resourcesManager,
                                    CapabilitiesManager capabilitiesService,
                                    CapabilityJobExecutorFactory capabilityJobExecutorFactory,
                                    CapabilityJobJpaRepository capabilityJobJpaRepository,
                                    CapabilityJobStateMachineFactory capabilityJobStateMachineFactory,
                                    SingleHostCapabilitiesConsulClient singleHostCapabilitiesConsulClient,
                                    SingleHostCapabilitiesVaultClient singleHostCapabilitiesVaultClient,
                                    KeycloakAdminClient keycloakAdminClient,
                                    @Value("${resource-management.capabilities.job-timeout-in-minutes:15}") int jobTimeoutInMinutes) {
        this.resourcesManager = resourcesManager;
        this.capabilitiesService = capabilitiesService;
        this.capabilityJobExecutorFactory = capabilityJobExecutorFactory;
        this.capabilityJobJpaRepository = capabilityJobJpaRepository;
        this.capabilityJobStateMachineFactory = capabilityJobStateMachineFactory;
        this.singleHostCapabilitiesConsulClient = singleHostCapabilitiesConsulClient;
        this.singleHostCapabilitiesVaultClient = singleHostCapabilitiesVaultClient;
        this.keycloakAdminClient = keycloakAdminClient;
        this.jobTimeoutInMinutes = jobTimeoutInMinutes;
    }

    @PostConstruct
    public void init() {
        var allCapabilityJobs = this.capabilityJobJpaRepository.findAll();
        for (var capabilityJob : allCapabilityJobs) {
            StateMachine<CapabilityJobState, CapabilityJobEvent> capabilityJobStateMachine = null;
            try {
                capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(capabilityJob, this);
                if (!CapabilityJobState.getStableStates().contains(capabilityJobStateMachine.getState().getId())) {
                    LOG.info("Capability job with id: " + capabilityJob.getId() + " was in unstable state '" + capabilityJob.getState() + "' " +
                            "during system restart, setting it to FAILED");
                    capabilityJob.addLogMessage("Set job to FAILED state because it was in unstable state '" +  capabilityJob.getState() + "' during system restart");
                    capabilityJob = this.capabilityJobJpaRepository.save(capabilityJob);
                    this.changeStateOfCapabilityJobStateMachine(capabilityJob, capabilityJobStateMachine, CapabilityJobEvent.ERROR_OCCURRED);
                }
            } catch (Exception e) {
                LOG.error("Error while initializing capability job state machine for capability job with id: {} ({})",
                        capabilityJob.getId(), e.getClass().getSimpleName());
            }
        }
    }

    //region CapabilityJobService
    @Override
    public List<CapabilityJob> getCapabilityJobsOfResource(UUID resourceId) {
        var capabilityJobsOfResource = this.capabilityJobJpaRepository.findByResourceId(resourceId);
        return capabilityJobsOfResource;
    }

    @Override
    public void initCapabilityJob(JwtAuthenticationToken jwtAuthenticationToken,
                                  UUID resourceId,
                                  UUID capabilityId,
                                  boolean skipInstall,
                                  Map<String, String> configParameters,
                                  boolean force,
                                  String fullPathOwnerGroupId) throws Exception {
        try {
            // Check if resource exists
            var accessToken = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
            var resource = this.resourcesManager.getResourceByIdOrThrow(resourceId, accessToken);
            // Check if capability exists
            var capability = this.capabilitiesService.getCapabilityByIdOrThrow(capabilityId);
            // Check if capability is already installed on resource
            var isCapabilityInstalledOnResource = this.capabilitiesService.isCapabilityInstalledOnResource(resourceId, capabilityId);
            if (isCapabilityInstalledOnResource) {
                throw new CapabilityAlreadyInstalledException(resource.getId(), capability.getId(), capability.getName());
            }
            // Check if uncompleted capability job already exists for the same capability
            var matchingCapabilityJobsOfResource = this.capabilityJobJpaRepository.findByResourceIdAndCapabilityId(resourceId, capabilityId);
            for (var capabilityJob : matchingCapabilityJobsOfResource) {
                var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(capabilityJob, this);
                if (!capabilityJobStateMachine.isComplete()) {
                    if (force) {
                        LOG.info("Capability job with id: " + capabilityJob.getId() + " was in uncompleted state '" + capabilityJob.getState() + "' " +
                                ", setting it to FAILED because init of new capability job was forced");
                        this.changeStateOfCapabilityJobStateMachine(capabilityJob, capabilityJobStateMachine, CapabilityJobEvent.ERROR_OCCURRED);
                        capabilityJob.addLogMessage("Set job to FAILED state because it was in uncompleted state '" +  capabilityJob.getState() + "' " +
                                "during system restart and init of new capability job was forced");
                        this.capabilityJobJpaRepository.save(capabilityJob);
                    }
                    else {
                        throw new CapabilityJobRuntimeException("Uncompleted capability job already exists for resource [id=" + resourceId + "] and capability [id=" + capabilityId + "]");
                    }
                }
            }
            // Create capability service
            var capabilityServiceStatus = CapabilityServiceStatus.INSTALL;
            if (skipInstall) {
                capabilityServiceStatus = CapabilityServiceStatus.READY;
            }
            var newCapabilityService = this.singleHostCapabilitiesConsulClient.addSingleHostCapabilityToNode(
                    capability,
                    resourceId,
                    capabilityServiceStatus,
                    skipInstall,
                    configParameters,
                    fullPathOwnerGroupId
            );
            // Create Keycloak role for capability service and assign it to users of resource
            this.singleHostCapabilitiesVaultClient.addSingleHostCapabilityServiceSecrets(
                    newCapabilityService,
                    configParameters,
                    fullPathOwnerGroupId
            );
            // Create and store capability job
            var capabilityJob = new CapabilityJob(UUID.randomUUID(), resourceId, capabilityId, skipInstall);
            capabilityJob.setConfigParameters(configParameters);
            capabilityJob = this.capabilityJobJpaRepository.save(capabilityJob);
            // Create state machine for capability job and trigger transition
            var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(capabilityJob, this);
            if (skipInstall) {
                this.changeStateOfCapabilityJobStateMachine(capabilityJob, capabilityJobStateMachine, CapabilityJobEvent.INSTALL_SKIPPED);
            } else {
                this.capabilityJobIdToJwtAuthToken.put(capabilityJob.getId(), jwtAuthenticationToken);
                this.changeStateOfCapabilityJobStateMachine(capabilityJob, capabilityJobStateMachine, CapabilityJobEvent.INSTALL_TRIGGERED);
            }
        }
        catch (Exception e) {
            LOG.error("Error while initializing capability job for resource [id={}] and capability [id={}] ({})", resourceId, capabilityId,
                    e.getClass().getSimpleName());
            this.cleanupCapabilityServiceOfResource(resourceId, capabilityId);
            throw new CapabilityRuntimeException(capabilityId, "Error while initializing capability job for resource [id=" + resourceId +
                    "] and capability [id=" + capabilityId + "]: " + e.getMessage());
        }
    }

    @Override
    public void uninstallCapability(JwtAuthenticationToken jwtAuthenticationToken, UUID resourceId, UUID capabilityId) throws Exception {
        var matchingCapabilityJobsOfResource = this.capabilityJobJpaRepository.findByResourceIdAndCapabilityId(resourceId, capabilityId);
        CapabilityJob uncompletedCapabilityJob = null;
        for (var capabilityJob : matchingCapabilityJobsOfResource) {
            var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(capabilityJob, this);
            if (!capabilityJobStateMachine.isComplete()) {
                uncompletedCapabilityJob = capabilityJob;
                break;
            }
        }

        if (uncompletedCapabilityJob == null) {
            throw new CapabilityJobRuntimeException("Can not uninstall capability because no uncompleted capability job found for resource [id=" +
                    resourceId + "] and capability [id=" + capabilityId + "]");
        }

        var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(uncompletedCapabilityJob, this);
        if (uncompletedCapabilityJob.getSkipInstall()) {
            this.changeStateOfCapabilityJobStateMachine(uncompletedCapabilityJob, capabilityJobStateMachine, CapabilityJobEvent.UNINSTALL_SKIPPED);
        }
        else {
            this.capabilityJobIdToJwtAuthToken.put(uncompletedCapabilityJob.getId(), jwtAuthenticationToken);
            this.changeStateOfCapabilityJobStateMachine(uncompletedCapabilityJob, capabilityJobStateMachine, CapabilityJobEvent.UNINSTALL_TRIGGERED);
        }
    }
    //endregion CapabilityJobService

    private void updateCapabilityServiceStatus(
            UUID resourceId,
            CapabilityService capabilityService,
            CapabilityServiceStatus newCapabilityServiceStatus
    ) throws ConsulLoginFailedException {
        capabilityService.setStatus(newCapabilityServiceStatus);

        singleHostCapabilitiesConsulClient.updateCapabilityService(
                
                resourceId,
                capabilityService
        );
    }

    private void handleInstallingStateEntry(CapabilityJob capabilityJob) throws Exception {
        try {
            var jwtAuthenticationToken = this.capabilityJobIdToJwtAuthToken.get(capabilityJob.getId());
            this.capabilityJobIdToJwtAuthToken.remove(capabilityJob.getId());
            var capabilityId = capabilityJob.getCapabilityId();
            var capability = this.capabilitiesService.getCapabilityByIdOrThrow(capabilityId);
            var capabilityService = this.singleHostCapabilitiesConsulClient.getCapabilityServiceOfResourceByCapabilityId(capabilityId, capabilityJob.getResourceId());

            var capabilityJobExecutor = this.capabilityJobExecutorFactory.create(capabilityJob, capabilityService, this);
            capabilityJobExecutor.installCapabilityOnResource(jwtAuthenticationToken);
            // The transition persisted the job before this entry action: persist ansibleJobId / log messages set by
            // the executor.
            this.capabilityJobJpaRepository.save(this.withCurrentVersion(capabilityJob));
            LOG.info("Installation of capability [id= " + capabilityJob.getId() + "] on resource [id= " + capabilityJob.getResourceId() + "] started");
        } catch (Exception e) {
            LOG.error("Error while installing capability of capability job [id={}] ({})", capabilityJob.getId(), e.getClass().getSimpleName());
            this.failCapabilityJob(capabilityJob, startFailureMessage("install", e));
        }
    }

    private void handleUninstallingStateEntry(CapabilityJob capabilityJob) throws Exception {
        try {
            var jwtAuthenticationToken = this.capabilityJobIdToJwtAuthToken.get(capabilityJob.getId());
            this.capabilityJobIdToJwtAuthToken.remove(capabilityJob.getId());
            var capabilityId = capabilityJob.getCapabilityId();
            var capability = this.capabilitiesService.getCapabilityByIdOrThrow(capabilityId);

            var capabilityService = this.singleHostCapabilitiesConsulClient.getCapabilityServiceOfResourceByCapabilityId(capabilityId, capabilityJob.getResourceId());
            // If capability service is managed, skip install and remove capability service from node
            if (capabilityService.getManaged()) {
                this.singleHostCapabilitiesConsulClient.removeSingleHostCapabilityFromNode( capability, capabilityJob.getResourceId());

                singleHostCapabilitiesVaultClient.deleteSingleHostCapabilityServiceSecrets(capabilityService.getServiceId());
            }

            var capabilityJobExecutor = this.capabilityJobExecutorFactory.create(capabilityJob, capabilityService, this);
            capabilityJobExecutor.uninstallCapabilityFromResource(jwtAuthenticationToken);
            // see handleInstallingStateEntry
            this.capabilityJobJpaRepository.save(this.withCurrentVersion(capabilityJob));

            LOG.info("Deinstallation of capability [id= " + capabilityJob.getId() + "] on resource [id= " + capabilityJob.getResourceId() + "] started");
        } catch (Exception e) {
            LOG.error("Error while uninstalling capability of capability job [id={}] ({})", capabilityJob.getId(), e.getClass().getSimpleName());
            this.failCapabilityJob(capabilityJob, startFailureMessage("uninstall", e));
        }
    }

    private boolean changeStateOfCapabilityJobStateMachine(CapabilityJob capabilityJob,
                                                            StateMachine<CapabilityJobState, CapabilityJobEvent> capabilityJobStateMachine,
                                                            CapabilityJobEvent event) {
        Message<CapabilityJobEvent> message = MessageBuilder.withPayload(event)
                .setHeader("capabilityJob", capabilityJob)
                .build();

        var result = capabilityJobStateMachine.sendEvent(Mono.just(message)).blockFirst();

        if (result.getResultType().equals(StateMachineEventResult.ResultType.DENIED)) {
            var currentState = result.getRegion().getState().getId();
            throw new EventNotAcceptedException(currentState.toString(), event.toString());
        }

        return true;
    }


    /**
     * Adds {@code message} to the log of the job and sends ERROR_OCCURRED (the transition persists the job). The
     * message must not contain tokens or other secrets.
     */
    private void failCapabilityJob(CapabilityJob capabilityJob, String message) {
        capabilityJob.addLogMessage(message);
        try {
            var currentCapabilityJob = this.withCurrentVersion(capabilityJob);
            var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(currentCapabilityJob, this);
            this.changeStateOfCapabilityJobStateMachine(currentCapabilityJob, capabilityJobStateMachine, CapabilityJobEvent.ERROR_OCCURRED);
        } catch (Exception e) {
            LOG.error("Error while setting capability job [id={}] to FAILED ({})", capabilityJob.getId(), e.getClass().getSimpleName());
        }
    }

    /**
     * The persisted job (current state and entity version) with the ansible job id and log messages of
     * {@code capabilityJob}. Needed because a state transition saves the job passed through it without updating that
     * object's entity version: the object of a state entry action is outdated, saving it again would fail.
     */
    private CapabilityJob withCurrentVersion(CapabilityJob capabilityJob) {
        var persistedCapabilityJob = this.capabilityJobJpaRepository.findById(capabilityJob.getId()).orElse(capabilityJob);
        if (persistedCapabilityJob != capabilityJob) {
            persistedCapabilityJob.setAnsibleJobId(capabilityJob.getAnsibleJobId());
            persistedCapabilityJob.setLogMessages(new ArrayList<>(capabilityJob.getLogMessages()));
        }
        return persistedCapabilityJob;
    }

    /** Own exceptions carry safe messages; for all others only the class name is used (may contain tokens). */
    private static String startFailureMessage(String operation, Exception e) {
        var detail = e instanceof CapabilityJobRuntimeException || e instanceof CapabilityRuntimeException
                ? e.getMessage() : e.getClass().getSimpleName();
        return "Failed to start " + operation + " job: " + detail;
    }

    /**
     * Fails capability jobs that are INSTALLING / UNINSTALLING for longer than the job timeout plus
     * {@link #STALE_JOB_GRACE_PERIOD}: no job event arrived (unknown submission outcome, lost event, broker outage).
     */
    @Scheduled(fixedDelayString = "${resource-management.capabilities.stale-job-check-interval-ms:60000}",
            initialDelayString = "${resource-management.capabilities.stale-job-check-interval-ms:60000}")
    public void failStaleCapabilityJobs() {
        this.failStaleCapabilityJobs(Instant.now());
    }

    void failStaleCapabilityJobs(Instant now) {
        List<CapabilityJob> runningCapabilityJobs;
        try {
            runningCapabilityJobs = this.capabilityJobJpaRepository.findByStateIn(RUNNING_STATES);
        } catch (RuntimeException e) {
            LOG.warn("Reading running capability jobs failed ({}), retrying later", e.getClass().getSimpleName());
            return;
        }
        var maxAge = Duration.ofMinutes(this.jobTimeoutInMinutes).plus(STALE_JOB_GRACE_PERIOD);
        for (var capabilityJob : runningCapabilityJobs) {
            var since = runningSince(capabilityJob);
            if (since.plus(maxAge).isAfter(now)) {
                continue;
            }
            LOG.warn("Capability job [id={}] is {} since {} without result of its ansible job [id={}], setting it to FAILED",
                    capabilityJob.getId(), capabilityJob.getState(), since, capabilityJob.getAnsibleJobId());
            this.failCapabilityJob(capabilityJob, "No result of the ansible job after " + maxAge.toMinutes()
                    + " minutes in state " + capabilityJob.getState() + ", setting job to FAILED");
        }
    }

    /** Time of the last transition into the current state; the creation time if there is none. */
    static Instant runningSince(CapabilityJob capabilityJob) {
        var currentState = String.valueOf(capabilityJob.getState());
        return capabilityJob.getStateTransitions().stream()
                .filter(transition -> currentState.equals(transition.getToState()))
                .map(transition -> transition.getTimestamp().toInstant())
                .max(Comparator.naturalOrder())
                .orElse(capabilityJob.getCreatedAt().toInstant());
    }

    private void handleUninstalledStateEntry(CapabilityJob capabilityJob) {
        try {
            if (!this.capabilitiesService.isCapabilityInstalledOnResource(capabilityJob.getResourceId(), capabilityJob.getCapabilityId())) {
                LOG.warn("Capability job [id=" + capabilityJob.getId() + "] is in state UNINSTALLED, but capability does not exist anymore, trying to cleanup anyway");
                this.cleanupCapabilityServiceOfResource(capabilityJob.getResourceId(), capabilityJob.getCapabilityId());
            } else {
                this.cleanupCapabilityServiceOfResource(capabilityJob.getResourceId(), capabilityJob.getCapabilityId());
                LOG.info("Capability [id=" + capabilityJob.getId() + "] successfully uninstalled from resource [id= " + capabilityJob.getResourceId() + "]");
            }
        } catch (ResourceNotFoundException e) {
            LOG.warn("Resource [id=" + capabilityJob.getResourceId() + "] does not exist => Skip removal of capability");
        } catch (ConsulLoginFailedException e) {
            LOG.error("Unable to remove capability [id=" + capabilityJob.getId() + "] from resource [id= " + capabilityJob.getResourceId() + "], " +
                    "because login to Consul failed: " + e.getMessage());
        } catch (IllegalAccessException e) {
            LOG.error("Unable to remove capability [id=" + capabilityJob.getId() + "] from resource [id= " + capabilityJob.getResourceId() + "], " +
                    "because access to Consul is not allowed: " + e.getMessage());
        }
    }

    private void cleanupCapabilityServiceOfResource(UUID resourceId, UUID capabilityId) throws ConsulLoginFailedException, IllegalAccessException {
        var capabilityService = singleHostCapabilitiesConsulClient.getCapabilityServiceOfResourceByCapabilityId(capabilityId, resourceId);
        if(capabilityService == null) {
            LOG.info("Resource [id=" + resourceId + " has no CapabilityService => Skip removal of capability");
            return;
        }

        this.singleHostCapabilitiesVaultClient.deleteSingleHostCapabilityServiceSecrets(capabilityService.getServiceId());
        this.singleHostCapabilitiesConsulClient.removeSingleHostCapabilityFromNode( capabilityService.getCapability(), resourceId);
    }

    //region CapabilityJobStateMachineListener
    @Override
    public void onStateEntry(CapabilityJob capabilityJob, CapabilityJobState enteredState) {
        try {
            switch (enteredState) {
                case INSTALLING -> {
                    this.handleInstallingStateEntry(capabilityJob);
                }

                case INSTALLED -> {
                    var capabilityService = this.singleHostCapabilitiesConsulClient
                            .getCapabilityServiceOfResourceByCapabilityId(capabilityJob.getCapabilityId(), capabilityJob.getResourceId());
                    this.updateCapabilityServiceStatus(capabilityJob.getResourceId(), capabilityService, CapabilityServiceStatus.READY);
                    LOG.info("Capability [id= " + capabilityJob.getId() + "] successfully installed on resource [id= " + capabilityJob.getResourceId() + "]");
                }

                case UNINSTALLING -> {
                    this.handleUninstallingStateEntry(capabilityJob);
                }

                case UNINSTALLED -> {
                    this.handleUninstalledStateEntry(capabilityJob);
                }

                case FAILED -> {
                    LOG.error("Capability job [id= " + capabilityJob.getId() + "] failed, trying to cleanup capability service");
                    this.capabilityJobIdToJwtAuthToken.remove(capabilityJob.getId());
                    this.cleanupCapabilityServiceOfResource(capabilityJob.getResourceId(), capabilityJob.getCapabilityId());
                }

                default -> {
                    LOG.warn("Capability job '{}' entered state '{}'", enteredState, capabilityJob.getId());
                }
            }
        }
        catch (Exception e) {
            LOG.error("Error while handling state entry for capability job [id={}] in state {} ({})", capabilityJob.getId(), enteredState,
                    e.getClass().getSimpleName());
        }
    }
    //endregion CapabilityJobStateMachineListener

    //region CapabilityJobExecutorListener
    @Override
    public void onCapabilityInstalled(CapabilityJob capabilityJob, CapabilityService capabilityService) {
        try {
            var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(capabilityJob, this);
            this.changeStateOfCapabilityJobStateMachine(capabilityJob, capabilityJobStateMachine, CapabilityJobEvent.INSTALL_COMPLETED);
        } catch (Exception e) {
            LOG.error("Error while handling capability installation for capability job [id={}] ({})", capabilityJob.getId(), e.getClass().getSimpleName());
        }
    }

    @Override
    public void onCapabilityUninstalled(CapabilityJob capabilityJob, CapabilityService capabilityService) {
        try {
            var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(capabilityJob, this);
            this.changeStateOfCapabilityJobStateMachine(capabilityJob, capabilityJobStateMachine, CapabilityJobEvent.UNINSTALL_COMPLETED);
        } catch (Exception e) {
            LOG.error("Error while handling capability uninstallation for capability job [id={}] ({})", capabilityJob.getId(), e.getClass().getSimpleName());
        }
    }

    @Override
    public void onError(CapabilityJob capabilityJob, CapabilityService capabilityService, Exception jobExecutorException) {
        // the executor and the job event handler only pass exceptions with safe messages
        this.failCapabilityJob(capabilityJob, jobExecutorException.getMessage());
    }
    //endregion CapabilityJobExecutorListener

    //region ResourceEventInternalListener
    @Override
    public void onResourceCreated(ResourceDTO resourceDTO) {
    }

    @Override
    public void onResourceUpdated(ResourceDTO resourceDTO) {
    }

    @Override
    public void onResourceDeleted(ResourceDTO resourceDTO) {
        // Cleanup all capability jobs of resource
        var capabilityJobsOfResource = this.capabilityJobJpaRepository.findByResourceId(resourceDTO.getId());
        this.capabilityJobJpaRepository.deleteAll(capabilityJobsOfResource);
        LOG.debug("Deleted " + capabilityJobsOfResource.size() + " capability jobs of resource [id=" + resourceDTO.getId() + "] because resource was deleted");
    }
    //endregion ResourceEventInternalListener


}
