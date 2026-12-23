package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import jakarta.annotation.PostConstruct;

import org.eclipse.slm.common.model.exceptions.EventNotAcceptedException;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.resources.ResourceDTO;
import org.eclipse.slm.resource_management.common.resources.ResourceEventInternalListener;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeMismatchException;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.resource_management.features.capabilities.CapabilitiesManager;
import org.eclipse.slm.resource_management.features.capabilities.CapabilityUtil;
import org.eclipse.slm.resource_management.features.capabilities.exceptions.CapabilityRuntimeException;
import org.eclipse.slm.resource_management.features.capabilities.model.Capability;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityServiceStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.DeviceCapabilityService;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.resource_management.features.capabilities.persistence.DeviceCapabilityServicePersistence;
import org.eclipse.slm.resource_management.features.device_capabilities.DeviceCapabilitiesVaultClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.Message;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.statemachine.StateMachine;
import org.springframework.statemachine.StateMachineEventResult;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Clock;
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

    private final DeviceCapabilityServicePersistence deviceCapabilityServicePersistence;

    private final DeviceCapabilitiesVaultClient deviceCapabilitiesVaultClient;

    private static final EnumSet<CapabilityJobState> RUNNING_STATES =
            EnumSet.of(CapabilityJobState.INSTALLING, CapabilityJobState.UNINSTALLING);

    /** States in which an error may fail a job: never a completed install (INSTALLED) or an end state. */
    private static final EnumSet<CapabilityJobState> FAILABLE_STATES =
            EnumSet.of(CapabilityJobState.CREATED, CapabilityJobState.INSTALLING, CapabilityJobState.UNINSTALLING);

    /** Attempts to append log messages of a running job when the job is changed concurrently. */
    static final int LOG_MESSAGE_APPEND_ATTEMPTS = 3;

    /** User token for starting the job; only needed until the job has been submitted. */
    private final Map<UUID, JwtAuthenticationToken> capabilityJobIdToJwtAuthToken = new ConcurrentHashMap<>();

    /** Optional: without it (e.g. in unit tests) the image variants of actions are not checked before a job. */
    private TargetRuntimeService targetRuntimeService;

    private final int jobTimeoutInMinutes;

    /**
     * Grace period on top of the effective action timeout before a job without result is failed (see
     * {@link #failStaleCapabilityJobs()}); covers queue wait, repository fetch and image pull of the ansible_service.
     */
    private final Duration staleGracePeriod;

    private final Clock clock;

    /** Optional: without it the Keycloak client of a resource is not deleted on uninstall. */
    private ResourceClientCredentialsIssuer resourceClientCredentialsIssuer;

    @Autowired
    public CapabilityJobServiceImpl(ResourcesManager resourcesManager,
                                    CapabilitiesManager capabilitiesService,
                                    CapabilityJobExecutorFactory capabilityJobExecutorFactory,
                                    CapabilityJobJpaRepository capabilityJobJpaRepository,
                                    CapabilityJobStateMachineFactory capabilityJobStateMachineFactory,
                                    DeviceCapabilityServicePersistence deviceCapabilityServicePersistence,
                                    DeviceCapabilitiesVaultClient deviceCapabilitiesVaultClient,
                                    @Value("${resource-management.capabilities.job-timeout-in-minutes:15}") int jobTimeoutInMinutes,
                                    @Value("${resource-management.capabilities.stale-grace-minutes:90}") int staleGraceMinutes) {
        this(resourcesManager, capabilitiesService, capabilityJobExecutorFactory, capabilityJobJpaRepository,
                capabilityJobStateMachineFactory, deviceCapabilityServicePersistence, deviceCapabilitiesVaultClient,
                jobTimeoutInMinutes, staleGraceMinutes, Clock.systemUTC());
    }

    CapabilityJobServiceImpl(ResourcesManager resourcesManager,
                             CapabilitiesManager capabilitiesService,
                             CapabilityJobExecutorFactory capabilityJobExecutorFactory,
                             CapabilityJobJpaRepository capabilityJobJpaRepository,
                             CapabilityJobStateMachineFactory capabilityJobStateMachineFactory,
                             DeviceCapabilityServicePersistence deviceCapabilityServicePersistence,
                             DeviceCapabilitiesVaultClient deviceCapabilitiesVaultClient,
                             int jobTimeoutInMinutes,
                             int staleGraceMinutes,
                             Clock clock) {
        this.resourcesManager = resourcesManager;
        this.capabilitiesService = capabilitiesService;
        this.capabilityJobExecutorFactory = capabilityJobExecutorFactory;
        this.capabilityJobJpaRepository = capabilityJobJpaRepository;
        this.capabilityJobStateMachineFactory = capabilityJobStateMachineFactory;
        this.deviceCapabilityServicePersistence = deviceCapabilityServicePersistence;
        this.deviceCapabilitiesVaultClient = deviceCapabilitiesVaultClient;
        if (staleGraceMinutes < 0) {
            throw new IllegalArgumentException("resource-management.capabilities.stale-grace-minutes must not be "
                    + "negative, but was " + staleGraceMinutes);
        }
        this.jobTimeoutInMinutes = jobTimeoutInMinutes;
        this.staleGracePeriod = Duration.ofMinutes(staleGraceMinutes);
        this.clock = clock;
    }

    @Autowired(required = false)
    void setResourceClientCredentialsIssuer(ResourceClientCredentialsIssuer resourceClientCredentialsIssuer) {
        this.resourceClientCredentialsIssuer = resourceClientCredentialsIssuer;
    }

    /**
     * Fails jobs that were CREATED during a restart: the user token needed to start their job is lost (memory only).
     * INSTALLING / UNINSTALLING jobs are kept: their ansible job may still run, its event (the queue survives the
     * restart) or the stale job check ({@link #failStaleCapabilityJobs()}) decides.
     */
    @PostConstruct
    public void init() {
        List<CapabilityJob> createdCapabilityJobs;
        try {
            createdCapabilityJobs = this.capabilityJobJpaRepository.findByStateIn(EnumSet.of(CapabilityJobState.CREATED));
        } catch (RuntimeException e) {
            LOG.error("Reading created capability jobs failed ({})", e.getClass().getSimpleName());
            return;
        }
        for (var capabilityJob : createdCapabilityJobs) {
            LOG.info("Capability job [id={}] was CREATED during system restart, setting it to FAILED", capabilityJob.getId());
            this.failCapabilityJob(capabilityJob.getId(), "Set job to FAILED state because it was in state CREATED "
                    + "during system restart", EnumSet.of(CapabilityJobState.CREATED));
        }
    }

    //region CapabilityJobService
    @Override
    public List<CapabilityJob> getCapabilityJobsOfResource(UUID resourceId) {
        var capabilityJobsOfResource = this.capabilityJobJpaRepository.findByResourceId(resourceId);
        return capabilityJobsOfResource;
    }

    @Autowired(required = false)
    public void setTargetRuntimeService(TargetRuntimeService targetRuntimeService) {
        this.targetRuntimeService = targetRuntimeService;
    }

    /**
     * Checks that the action of the capability can run on the resource (see
     * {@link TargetRuntimeService#selectOrProbe}); starts the probe if the resource is not profiled yet.
     *
     * @throws TargetRuntimeMismatchException (409) if the resource is not profiled yet or no image of the action fits
     */
    private void checkTargetRuntime(JwtAuthenticationToken jwtAuthenticationToken, Capability capability,
                                    ActionType actionType, UUID resourceId) {
        if (this.targetRuntimeService == null
                || !(capability.getActions().get(actionType) instanceof AnsibleAction action)) {
            return;
        }
        var selection = this.targetRuntimeService.selectOrProbe(action.getImage(), action.getImages(),
                List.of(resourceId), jwtAuthenticationToken);
        if (!selection.isRunnable()) {
            throw new TargetRuntimeMismatchException(actionType + " of capability '" + capability.getName()
                    + "' on resource [id='" + resourceId + "']", selection);
        }
    }

    @Override
    public void initCapabilityJob(JwtAuthenticationToken jwtAuthenticationToken,
                                  UUID resourceId,
                                  UUID capabilityId,
                                  boolean skipInstall,
                                  Map<String, String> configParameters,
                                  boolean force,
                                  String fullPathOwnerGroupId) throws Exception {
        // Preconditions are checked before anything is created: their exceptions are client errors (404 / 409) and
        // must neither be wrapped into a 500 nor trigger the cleanup below, which would remove the capability
        // service of an existing installation or of a running capability job
        var capability = this.checkPreconditionsOfCapabilityJob(jwtAuthenticationToken, resourceId, capabilityId, force);
        if (!skipInstall) {
            // Callers without an installation dialog send no values: complete them with the defaults of the definition
            configParameters = CapabilityUtil.withDefaultConfigParameters(capability, configParameters);
            this.checkTargetRuntime(jwtAuthenticationToken, capability, ActionType.INSTALL, resourceId);
        }
        try {
            // Create capability service
            var capabilityServiceStatus = CapabilityServiceStatus.INSTALL;
            if (skipInstall) {
                capabilityServiceStatus = CapabilityServiceStatus.READY;
            }
            var newCapabilityService = this.deviceCapabilityServicePersistence.addDeviceCapability(
                    capability,
                    resourceId,
                    capabilityServiceStatus,
                    skipInstall,
                    configParameters,
                    fullPathOwnerGroupId,
                    this.deviceCapabilitiesVaultClient.getVaultGroupId(fullPathOwnerGroupId)
            );
            this.deviceCapabilitiesVaultClient.addDeviceCapabilityServiceSecrets(newCapabilityService, configParameters);
            // Create and store capability job
            var capabilityJob = new CapabilityJob(UUID.randomUUID(), resourceId, capabilityId, skipInstall);
            // the job is returned by the API and sent as event: secret parameters are only in Vault
            capabilityJob.setConfigParameters(CapabilityUtil.withoutSecretConfigParameter(capability, configParameters));
            capabilityJob = this.capabilityJobJpaRepository.save(capabilityJob);
            // Create state machine for capability job and trigger transition
            var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(capabilityJob, this);
            if (skipInstall) {
                this.changeStateOfCapabilityJobStateMachine(capabilityJob, capabilityJobStateMachine, CapabilityJobEvent.INSTALL_SKIPPED);
            } else {
                this.capabilityJobIdToJwtAuthToken.put(capabilityJob.getId(), jwtAuthenticationToken);
                capabilityJob.setAnsibleJobId(null);
                try {
                    this.changeStateOfCapabilityJobStateMachine(capabilityJob, capabilityJobStateMachine, CapabilityJobEvent.INSTALL_TRIGGERED);
                } finally {
                    this.capabilityJobIdToJwtAuthToken.remove(capabilityJob.getId());
                }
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

    /**
     * Checks that resource and capability exist, that the capability is not yet installed on the resource and that
     * no uncompleted capability job exists for both (unless {@code force} is set, then such jobs are failed).
     *
     * @return the capability to install
     */
    private Capability checkPreconditionsOfCapabilityJob(JwtAuthenticationToken jwtAuthenticationToken,
                                                         UUID resourceId,
                                                         UUID capabilityId,
                                                         boolean force) throws Exception {
        // Check if resource exists
        var userContext = DelayedJobToken.accessOf(jwtAuthenticationToken);
        var resource = this.resourcesManager.getResourceByIdOrThrow(resourceId, userContext);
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
                    LOG.info("Capability job [id={}] is in uncompleted state {}, setting it to FAILED because init "
                            + "of new capability job was forced", capabilityJob.getId(), capabilityJob.getState());
                    this.failCapabilityJob(capabilityJob.getId(), "Set job to FAILED state because it was in "
                            + "uncompleted state '" + capabilityJob.getState() + "' and init of new capability job "
                            + "was forced", EnumSet.of(capabilityJob.getState()));
                }
                else {
                    throw new UncompletedCapabilityJobExistsException(resourceId, capabilityId, capabilityJob.getId(),
                            capabilityJob.getState());
                }
            }
        }
        return capability;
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
            this.removeCapabilityServiceWithoutInstallation(jwtAuthenticationToken, resourceId, capabilityId,
                    matchingCapabilityJobsOfResource);
            return;
        }

        if (!uncompletedCapabilityJob.getSkipInstall()) {
            this.checkTargetRuntime(jwtAuthenticationToken,
                    this.capabilitiesService.getCapabilityByIdOrThrow(capabilityId), ActionType.UNINSTALL, resourceId);
        }
        var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(uncompletedCapabilityJob, this);
        if (uncompletedCapabilityJob.getSkipInstall()) {
            this.changeStateOfCapabilityJobStateMachine(uncompletedCapabilityJob, capabilityJobStateMachine, CapabilityJobEvent.UNINSTALL_SKIPPED);
        }
        else {
            this.capabilityJobIdToJwtAuthToken.put(uncompletedCapabilityJob.getId(), jwtAuthenticationToken);
            // persisted with the transition: until the uninstall job is submitted, no ansible job id is known and
            // events are matched by their correlation type only
            uncompletedCapabilityJob.setAnsibleJobId(null);
            try {
                this.changeStateOfCapabilityJobStateMachine(uncompletedCapabilityJob, capabilityJobStateMachine, CapabilityJobEvent.UNINSTALL_TRIGGERED);
            } finally {
                this.capabilityJobIdToJwtAuthToken.remove(uncompletedCapabilityJob.getId());
            }
        }
    }

    /**
     * Uninstall without an uncompleted capability job, e.g. after a failed install: there is nothing to uninstall on
     * the resource. A capability service left over (its cleanup failed) is removed with its secrets; without one the
     * capability is not installed (404).
     */
    private void removeCapabilityServiceWithoutInstallation(JwtAuthenticationToken jwtAuthenticationToken,
                                                            UUID resourceId,
                                                            UUID capabilityId,
                                                            List<CapabilityJob> capabilityJobs) throws Exception {
        // the user must have access to the resource, as for install
        this.resourcesManager.getResourceByIdOrThrow(resourceId, DelayedJobToken.accessOf(jwtAuthenticationToken));
        var lastJobState = capabilityJobs.stream()
                .max(Comparator.comparing(CapabilityJob::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .map(job -> "last capability job [id='" + job.getId() + "'] is in state " + job.getState())
                .orElse("no capability job exists");
        var capabilityService = this.deviceCapabilityServicePersistence
                .getCapabilityServiceOfResourceByCapabilityId(capabilityId, resourceId);
        if (capabilityService == null) {
            LOG.warn("Uninstall of capability [id={}] from resource [id={}] rejected: not installed, {}", capabilityId,
                    resourceId, lastJobState);
            throw new CapabilityNotInstalledException(resourceId, capabilityId, lastJobState);
        }
        LOG.warn("Uninstall of capability [id={}] from resource [id={}] without uncompleted capability job ({}): "
                + "removing the left over capability service [id={}]", capabilityId, resourceId, lastJobState,
                capabilityService.getServiceId());
        this.cleanupCapabilityServiceOfResource(resourceId, capabilityId);
    }
    //endregion CapabilityJobService

    private void updateCapabilityServiceStatus(
            UUID resourceId,
            CapabilityService capabilityService,
            CapabilityServiceStatus newCapabilityServiceStatus
    ) {
        capabilityService.setStatus(newCapabilityServiceStatus);

        deviceCapabilityServicePersistence.updateCapabilityService(
                (DeviceCapabilityService) capabilityService
        );
    }

    private void handleInstallingStateEntry(CapabilityJob capabilityJob) {
        try {
            var jwtAuthenticationToken = this.capabilityJobIdToJwtAuthToken.remove(capabilityJob.getId());
            var capabilityService = this.deviceCapabilityServicePersistence.getCapabilityServiceOfResourceByCapabilityId(
                    capabilityJob.getCapabilityId(), capabilityJob.getResourceId());

            var logMessageCount = capabilityJob.getLogMessages().size();
            var capabilityJobExecutor = this.capabilityJobExecutorFactory.create(capabilityJob, capabilityService, this);
            capabilityJobExecutor.installCapabilityOnResource(jwtAuthenticationToken);
            this.persistSubmission(capabilityJob, logMessageCount);
            LOG.info("Installation of capability [id= " + capabilityJob.getId() + "] on resource [id= " + capabilityJob.getResourceId() + "] started");
        } catch (Exception e) {
            LOG.error("Error while installing capability of capability job [id={}] ({})", capabilityJob.getId(), e.getClass().getSimpleName());
            this.failCapabilityJob(capabilityJob.getId(), startFailureMessage("install", e), FAILABLE_STATES);
        }
    }

    private void handleUninstallingStateEntry(CapabilityJob capabilityJob) {
        try {
            var jwtAuthenticationToken = this.capabilityJobIdToJwtAuthToken.remove(capabilityJob.getId());
            var capabilityService = this.deviceCapabilityServicePersistence.getCapabilityServiceOfResourceByCapabilityId(
                    capabilityJob.getCapabilityId(), capabilityJob.getResourceId());
            // A managed capability service has no uninstall job: remove it and complete the uninstall directly
            if (capabilityService.getManaged()) {
                this.deviceCapabilityServicePersistence.removeDeviceCapability(capabilityService.getCapability(),
                        capabilityJob.getResourceId());
                this.deviceCapabilitiesVaultClient.deleteDeviceCapabilityServiceSecrets(capabilityService);
                LOG.info("Removed managed capability of capability job [id={}] from resource [id={}]", capabilityJob.getId(),
                        capabilityJob.getResourceId());
                this.transitionIfInState(capabilityJob.getId(), CapabilityJobEvent.UNINSTALL_COMPLETED,
                        EnumSet.of(CapabilityJobState.UNINSTALLING), null);
                return;
            }

            var logMessageCount = capabilityJob.getLogMessages().size();
            var capabilityJobExecutor = this.capabilityJobExecutorFactory.create(capabilityJob, capabilityService, this);
            capabilityJobExecutor.uninstallCapabilityFromResource(jwtAuthenticationToken);
            this.persistSubmission(capabilityJob, logMessageCount);

            LOG.info("Deinstallation of capability [id= " + capabilityJob.getId() + "] on resource [id= " + capabilityJob.getResourceId() + "] started");
        } catch (Exception e) {
            LOG.error("Error while uninstalling capability of capability job [id={}] ({})", capabilityJob.getId(), e.getClass().getSimpleName());
            this.failCapabilityJob(capabilityJob.getId(), startFailureMessage("uninstall", e), FAILABLE_STATES);
        }
    }

    /**
     * Persists what the executor changed on the (outdated) job object of the state entry action: the ansible job id
     * by a targeted update, new log messages by appending them to the persisted job. Concurrent changes (e.g. a fast
     * job event) are kept. A failure is logged only and never fails the job: the job is already running.
     */
    private void persistSubmission(CapabilityJob capabilityJob, int logMessageCountBeforeSubmission) {
        if (capabilityJob.getAnsibleJobId() != null) {
            try {
                this.capabilityJobJpaRepository.updateAnsibleJobId(capabilityJob.getId(), capabilityJob.getAnsibleJobId());
            } catch (RuntimeException e) {
                LOG.warn("Storing the ansible job id of capability job [id={}] failed ({})", capabilityJob.getId(),
                        e.getClass().getSimpleName());
            }
        }
        var logMessages = capabilityJob.getLogMessages();
        if (logMessages.size() > logMessageCountBeforeSubmission) {
            this.appendLogMessages(capabilityJob.getId(),
                    new ArrayList<>(logMessages.subList(logMessageCountBeforeSubmission, logMessages.size())));
        }
    }

    /** Appends {@code newLogMessages} to the persisted job (merge with concurrent changes); never throws. */
    private void appendLogMessages(UUID capabilityJobId, List<String> newLogMessages) {
        for (int attempt = 1; attempt <= LOG_MESSAGE_APPEND_ATTEMPTS; attempt++) {
            try {
                var persistedCapabilityJob = this.capabilityJobJpaRepository.findById(capabilityJobId).orElse(null);
                if (persistedCapabilityJob == null) {
                    return;
                }
                persistedCapabilityJob.getLogMessages().addAll(newLogMessages);
                this.capabilityJobJpaRepository.save(persistedCapabilityJob);
                return;
            } catch (ObjectOptimisticLockingFailureException e) {
                LOG.debug("Capability job [id={}] changed concurrently while appending log messages (attempt {})",
                        capabilityJobId, attempt);
            } catch (RuntimeException e) {
                LOG.warn("Storing log messages of capability job [id={}] failed ({})", capabilityJobId,
                        e.getClass().getSimpleName());
                return;
            }
        }
        LOG.warn("Storing log messages of capability job [id={}] failed (ObjectOptimisticLockingFailureException)",
                capabilityJobId);
    }

    /**
     * Sends {@code event} to the state machine of {@code capabilityJob}.
     *
     * @throws EventNotAcceptedException                if the current state does not accept the event
     * @throws ObjectOptimisticLockingFailureException if the job was changed concurrently (state change skipped)
     */
    private boolean changeStateOfCapabilityJobStateMachine(CapabilityJob capabilityJob,
                                                            StateMachine<CapabilityJobState, CapabilityJobEvent> capabilityJobStateMachine,
                                                            CapabilityJobEvent event) {
        Message<CapabilityJobEvent> message = MessageBuilder.withPayload(event)
                .setHeader("capabilityJob", capabilityJob)
                .build();

        var result = capabilityJobStateMachine.sendEvent(Mono.just(message)).blockFirst();

        var persistenceError = capabilityJobStateMachine.getExtendedState().getVariables()
                .remove(CapabilityJobStateMachineInterceptor.PERSISTENCE_ERROR);
        if (persistenceError instanceof RuntimeException e) {
            throw e;
        }

        if (result.getResultType().equals(StateMachineEventResult.ResultType.DENIED)) {
            var currentState = result.getRegion().getState().getId();
            throw new EventNotAcceptedException(currentState.toString(), event.toString());
        }

        return true;
    }

    /**
     * Reloads the job and sends {@code event} only if its current state is one of {@code expectedStates}; otherwise
     * (job completed or failed in the meantime, outdated caller) nothing happens. {@code logMessage} (optional, must not
     * contain secrets) is added to the reloaded job and persisted with the transition. If the job is changed
     * concurrently between reload and transition, reload and transition are retried once.
     *
     * @return whether the event was applied
     */
    boolean transitionIfInState(UUID capabilityJobId, CapabilityJobEvent event, Set<CapabilityJobState> expectedStates,
                                String logMessage) {
        for (int attempt = 1; ; attempt++) {
            var capabilityJob = this.capabilityJobJpaRepository.findById(capabilityJobId).orElse(null);
            if (capabilityJob == null) {
                LOG.info("Not sending {} to capability job [id={}]: job does not exist", event, capabilityJobId);
                return false;
            }
            if (!expectedStates.contains(capabilityJob.getState())) {
                LOG.info("Not sending {} to capability job [id={}] in state {}", event, capabilityJobId, capabilityJob.getState());
                return false;
            }
            if (logMessage != null) {
                capabilityJob.addLogMessage(logMessage);
            }
            try {
                var capabilityJobStateMachine = this.capabilityJobStateMachineFactory.create(capabilityJob, this);
                return this.changeStateOfCapabilityJobStateMachine(capabilityJob, capabilityJobStateMachine, event);
            } catch (ObjectOptimisticLockingFailureException e) {
                if (attempt >= 2) {
                    throw e;
                }
                LOG.info("Capability job [id={}] changed concurrently, retrying {}", capabilityJobId, event);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new CapabilityJobRuntimeException(capabilityJobId, "Creating the state machine failed ("
                        + e.getClass().getSimpleName() + ")");
            }
        }
    }

    /**
     * Fails the job with {@code message} (must not contain secrets) if its freshly loaded state is one of
     * {@code expectedStates} (see {@link #transitionIfInState}); never throws.
     */
    private void failCapabilityJob(UUID capabilityJobId, String message, Set<CapabilityJobState> expectedStates) {
        try {
            this.transitionIfInState(capabilityJobId, CapabilityJobEvent.ERROR_OCCURRED, expectedStates, message);
        } catch (Exception e) {
            LOG.error("Error while setting capability job [id={}] to FAILED ({})", capabilityJobId, e.getClass().getSimpleName());
        }
    }

    /** Own exceptions carry safe messages; for all others only the class name is used (may contain tokens). */
    private static String startFailureMessage(String operation, Exception e) {
        var detail = e instanceof CapabilityJobRuntimeException || e instanceof CapabilityRuntimeException
                ? e.getMessage() : e.getClass().getSimpleName();
        return "Failed to start " + operation + " job: " + detail;
    }

    /**
     * Fails capability jobs that are INSTALLING / UNINSTALLING for longer than the timeout of their running action
     * (see {@link #effectiveTimeoutMinutes}) plus the stale grace period
     * ({@code resource-management.capabilities.stale-grace-minutes}): no job event arrived (unknown submission outcome,
     * lost event, broker outage).
     */
    @Scheduled(fixedDelayString = "${resource-management.capabilities.stale-job-check-interval-ms:60000}",
            initialDelayString = "${resource-management.capabilities.stale-job-check-interval-ms:60000}")
    public void failStaleCapabilityJobs() {
        var now = this.clock.instant();
        List<CapabilityJob> runningCapabilityJobs;
        try {
            runningCapabilityJobs = this.capabilityJobJpaRepository.findByStateIn(RUNNING_STATES);
        } catch (RuntimeException e) {
            LOG.warn("Reading running capability jobs failed ({}), retrying later", e.getClass().getSimpleName());
            return;
        }
        // capabilities looked up in this run (empty if not resolvable)
        Map<UUID, Optional<Capability>> capabilities = new HashMap<>();
        for (var capabilityJob : runningCapabilityJobs) {
            var since = runningSince(capabilityJob);
            var maxAge = Duration.ofMinutes(this.effectiveTimeoutMinutes(capabilityJob, capabilities))
                    .plus(this.staleGracePeriod);
            if (since.plus(maxAge).isAfter(now)) {
                continue;
            }
            LOG.warn("Capability job [id={}] is {} since {} without result of its ansible job [id={}], setting it to FAILED",
                    capabilityJob.getId(), capabilityJob.getState(), since, capabilityJob.getAnsibleJobId());
            this.failCapabilityJob(capabilityJob.getId(), "No result of the ansible job after " + maxAge.toMinutes()
                    + " minutes in state " + capabilityJob.getState() + ", setting job to FAILED",
                    EnumSet.of(capabilityJob.getState()));
        }
    }

    /**
     * Timeout (minutes) of the action the job runs: the UNINSTALL action while UNINSTALLING, else the INSTALL action
     * of the job's capability. As sent with the job ({@link AnsibleAction#toDto}), the action's own timeout wins over
     * the configured default; the default is also used if the capability (deleted) or the action cannot be resolved.
     */
    private int effectiveTimeoutMinutes(CapabilityJob capabilityJob, Map<UUID, Optional<Capability>> capabilities) {
        var actionType = capabilityJob.getState() == CapabilityJobState.UNINSTALLING
                ? ActionType.UNINSTALL : ActionType.INSTALL;
        var action = capabilities.computeIfAbsent(capabilityJob.getCapabilityId(), this::findCapability)
                .map(capability -> capability.getActions().get(actionType))
                .orElse(null);
        if (action instanceof AnsibleAction ansibleAction && ansibleAction.getTimeoutMinutes() != null) {
            return ansibleAction.getTimeoutMinutes();
        }
        return this.jobTimeoutInMinutes;
    }

    private Optional<Capability> findCapability(UUID capabilityId) {
        try {
            return Optional.ofNullable(this.capabilitiesService.getCapabilityByIdOrThrow(capabilityId));
        } catch (RuntimeException e) {
            LOG.info("Capability [id={}] not resolvable ({}), using the default job timeout for the stale job check",
                    capabilityId, e.getClass().getSimpleName());
            return Optional.empty();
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
        } catch (IllegalAccessException e) {
            LOG.error("Unable to remove capability [id=" + capabilityJob.getId() + "] from resource [id= " + capabilityJob.getResourceId() + "]: " + e.getMessage());
        }
        this.deleteResourceClientIfNoLongerNeeded(capabilityJob);
    }

    /**
     * After an uninstall of a capability that requested Keycloak client credentials, deletes the client of the
     * resource unless another capability still installed on the resource requested them too (the client is per
     * resource). Best effort: errors are only logged.
     */
    private void deleteResourceClientIfNoLongerNeeded(CapabilityJob capabilityJob) {
        if (this.resourceClientCredentialsIssuer == null) {
            return;
        }
        try {
            var uninstalledCapability = this.findCapability(capabilityJob.getCapabilityId());
            if (uninstalledCapability.isEmpty() || !issuesResourceClientCredentials(uninstalledCapability.get())) {
                return;
            }
            var stillNeeded = this.deviceCapabilityServicePersistence
                    .getDeviceCapabilityServicesOfResource(capabilityJob.getResourceId()).stream()
                    .filter(service -> service.getCapability() != null
                            && !capabilityJob.getCapabilityId().equals(service.getCapability().getId()))
                    .anyMatch(service -> issuesResourceClientCredentials(service.getCapability()));
            if (stillNeeded) {
                LOG.info("Keeping the Keycloak client of resource [id={}]: another installed capability uses it",
                        capabilityJob.getResourceId());
                return;
            }
            this.resourceClientCredentialsIssuer.deleteClient(capabilityJob.getResourceId());
        } catch (RuntimeException e) {
            LOG.warn("Deleting the Keycloak client of resource [id={}] after uninstall failed ({})",
                    capabilityJob.getResourceId(), e.getClass().getSimpleName());
        }
    }

    private static boolean issuesResourceClientCredentials(Capability capability) {
        return capability.getActions().get(ActionType.INSTALL) instanceof AnsibleAction ansibleAction
                && ansibleAction.getIssueResourceClientCredentials();
    }

    private void cleanupCapabilityServiceOfResource(UUID resourceId, UUID capabilityId) throws IllegalAccessException {
        var capabilityService = deviceCapabilityServicePersistence.getCapabilityServiceOfResourceByCapabilityId(capabilityId, resourceId);
        if(capabilityService == null) {
            LOG.info("Resource [id=" + resourceId + " has no CapabilityService => Skip removal of capability");
            return;
        }

        this.deviceCapabilitiesVaultClient.deleteDeviceCapabilityServiceSecrets(capabilityService);
        this.deviceCapabilityServicePersistence.removeDeviceCapability(capabilityService.getCapability(), resourceId);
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
                    var capabilityService = this.deviceCapabilityServicePersistence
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
    /** Completes the install if the job is (still) INSTALLING; {@code capabilityJob} is only used for its id. */
    @Override
    public void onCapabilityInstalled(CapabilityJob capabilityJob, CapabilityService capabilityService) {
        try {
            this.transitionIfInState(capabilityJob.getId(), CapabilityJobEvent.INSTALL_COMPLETED,
                    EnumSet.of(CapabilityJobState.INSTALLING), null);
        } catch (Exception e) {
            LOG.error("Error while handling capability installation for capability job [id={}] ({})", capabilityJob.getId(), e.getClass().getSimpleName());
        }
    }

    /** Completes the uninstall if the job is (still) UNINSTALLING; {@code capabilityJob} is only used for its id. */
    @Override
    public void onCapabilityUninstalled(CapabilityJob capabilityJob, CapabilityService capabilityService) {
        try {
            this.transitionIfInState(capabilityJob.getId(), CapabilityJobEvent.UNINSTALL_COMPLETED,
                    EnumSet.of(CapabilityJobState.UNINSTALLING), null);
        } catch (Exception e) {
            LOG.error("Error while handling capability uninstallation for capability job [id={}] ({})", capabilityJob.getId(), e.getClass().getSimpleName());
        }
    }

    /**
     * Fails the job if it is still in the state the caller saw ({@code capabilityJob.getState()}, one of CREATED,
     * INSTALLING, UNINSTALLING): a late error never tears down a job that completed or moved on in the meantime.
     */
    @Override
    public void onError(CapabilityJob capabilityJob, CapabilityService capabilityService, Exception jobExecutorException) {
        var seenState = capabilityJob.getState();
        if (seenState == null || !FAILABLE_STATES.contains(seenState)) {
            LOG.info("Not failing capability job [id={}] seen in state {}", capabilityJob.getId(), seenState);
            return;
        }
        // the executor and the job event handler only pass exceptions with safe messages
        this.failCapabilityJob(capabilityJob.getId(), jobExecutorException.getMessage(), EnumSet.of(seenState));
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
