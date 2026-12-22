package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.ansible_service.api.model.NamedSecretRef;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectionStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Submits the jobs of service operations (deploy / update / undeploy) to the ansible_service and keeps the running
 * operations in memory until their result arrives as job event (see {@link ServiceJobEventHandler}). Key is
 * {@code <correlationType>:<serviceInstanceId>}, so at most one operation per type runs for a service instance.
 *
 * <p>Running deployments, updates, rollbacks and undeployments are persisted ({@link RunningOperationStore}) and
 * restored after a restart ({@link RunningOperationRecovery}), checks are not: after a restart events for them are
 * ignored. Only
 * a single replica of the service management may consume the job events. Entries without result after the timeout sent with the job
 * (action timeout or configured default) plus the stale grace period
 * ({@code service-management.deployment.stale-grace-minutes}, covering queue wait, repository fetch and image pull)
 * are dropped, so the map cannot grow unbounded.
 */
@Component
public class ServiceJobRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceJobRegistry.class);

    private final AnsibleJobSubmitter ansibleJobSubmitter;

    private final int jobTimeoutInMinutes;

    private final Duration staleGracePeriod;

    private final Clock clock;

    private final Map<String, ServiceJobRun> serviceJobRuns = new ConcurrentHashMap<>();

    /** Keeps running operations over a restart, see {@link RunningOperationRecovery}; null in unit tests. */
    private volatile RunningOperationStore runningOperationStore;

    @Autowired(required = false)
    public void setRunningOperationStore(RunningOperationStore runningOperationStore) {
        this.runningOperationStore = runningOperationStore;
    }

    /**
     * Registers a run that was running before a restart again (no submission). Returns false if an operation of the
     * same key is already registered.
     */
    boolean restore(ServiceJobRun jobRun) {
        return this.serviceJobRuns.putIfAbsent(jobRun.getKey(), jobRun) == null;
    }

    @Autowired
    public ServiceJobRegistry(AnsibleJobSubmitter ansibleJobSubmitter,
                              @Value("${service-management.deployment.job-timeout-in-minutes:15}") int jobTimeoutInMinutes,
                              @Value("${service-management.deployment.stale-grace-minutes:90}") int staleGraceMinutes) {
        this(ansibleJobSubmitter, jobTimeoutInMinutes, staleGraceMinutes, Clock.systemUTC());
    }

    ServiceJobRegistry(AnsibleJobSubmitter ansibleJobSubmitter, int jobTimeoutInMinutes, int staleGraceMinutes,
                       Clock clock) {
        this.ansibleJobSubmitter = ansibleJobSubmitter;
        this.jobTimeoutInMinutes = jobTimeoutInMinutes;
        this.staleGracePeriod = Duration.ofMinutes(staleGraceMinutes);
        this.clock = clock;
    }

    /**
     * Registers {@code jobRun} and submits {@code action} with correlation {@code (jobRun.correlationType,
     * jobRun.serviceInstanceId)}. {@code supported_connection_types} (lowercase, sorted) is added to {@code vars}. The
     * run is registered before the submission, so an early event finds it; the returned ansible job id is stored
     * afterwards.
     *
     * <p>If the outcome of the submission is unknown, the entry is kept (a job event or the stale entry cleanup
     * decides), the job is never submitted again and the operation counts as accepted.
     *
     * @throws ResponseStatusException 409 if an operation of the same type is already running for the service
     *                                 instance; the status mapped by {@link AnsibleJobRejectionStatus} if the
     *                                 ansible_service rejected the job (the entry is removed then)
     */
    public void submit(ServiceJobRun jobRun, String userToken, AnsibleAction action, UUID resourceId,
                       String serviceName, Map<String, Object> vars) {
        this.submit(jobRun, userToken, action, resourceId, serviceName, vars, List.of(), Map.of());
    }

    /**
     * Like {@link #submit(ServiceJobRun, String, AnsibleAction, UUID, String, Map)} with per-operation secrets:
     * {@code extraSecretRefs} are added to the secret refs of the action (exposed as {@code slm_secrets.refs.<name>},
     * e.g. docker registry credentials) and {@code secretVars} are sent as secret playbook variables
     * ({@code slm_secrets.params.<name>}). Neither appears in logs.
     */
    public void submit(ServiceJobRun jobRun, String userToken, AnsibleAction action, UUID resourceId,
                       String serviceName, Map<String, Object> vars, List<NamedSecretRef> extraSecretRefs,
                       Map<String, String> secretVars) {
        this.submit(jobRun, userToken, action, resourceId, null, serviceName, vars, extraSecretRefs, secretVars);
    }

    /**
     * Like {@link #submit(ServiceJobRun, String, AnsibleAction, UUID, String, Map, List, Map)}, but the job runs on
     * several resources, each with extra inventory groups (e.g. the members of a cluster with their member types).
     */
    public void submitToTargets(ServiceJobRun jobRun, String userToken, AnsibleAction action,
                                List<AnsibleJobTargetDTO> targets, String serviceName, Map<String, Object> vars,
                                List<NamedSecretRef> extraSecretRefs, Map<String, String> secretVars) {
        this.submit(jobRun, userToken, action, null, targets, serviceName, vars, extraSecretRefs, secretVars);
    }

    private void submit(ServiceJobRun jobRun, String userToken, AnsibleAction action, UUID resourceId,
                        List<AnsibleJobTargetDTO> targets, String serviceName, Map<String, Object> vars,
                        List<NamedSecretRef> extraSecretRefs, Map<String, String> secretVars) {
        var key = jobRun.getKey();
        var actionDto = withExtraSecretRefs(action.toDto(this.jobTimeoutInMinutes), extraSecretRefs);
        jobRun.setSubmittedAt(this.clock.instant());
        jobRun.setTimeoutMinutes(actionDto.timeoutMinutes());
        jobRun.setAnsibleJobId(null);
        if (this.serviceJobRuns.putIfAbsent(key, jobRun) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Service instance [id='"
                    + jobRun.getServiceInstanceId() + "'] has a running operation " + jobRun.getCorrelationType());
        }

        var jobVars = new HashMap<>(vars);
        jobVars.put("supported_connection_types", actionDto.connectionTypes().stream().sorted().toList());
        var correlation = new JobCorrelation(jobRun.getCorrelationType(), jobRun.getServiceInstanceId().toString());
        try {
            var jobSecretVars = secretVars == null ? Map.<String, String>of() : secretVars;
            var onBehalfOf = jobRun.getOnBehalfOf();
            if (onBehalfOf != null && targets == null && resourceId != null) {
                targets = List.of(new AnsibleJobTargetDTO(resourceId, null));
            }
            var ansibleJob = targets != null
                    ? (onBehalfOf == null
                            ? this.ansibleJobSubmitter.submitToTargets(userToken, actionDto, targets, serviceName,
                                    jobVars, jobSecretVars, correlation, null)
                            : this.ansibleJobSubmitter.submitToTargets(userToken, actionDto, targets, serviceName,
                                    jobVars, jobSecretVars, correlation, null, onBehalfOf))
                    : this.ansibleJobSubmitter.submit(userToken, actionDto, resourceId, serviceName, jobVars,
                            jobSecretVars, correlation);
            jobRun.setAnsibleJobId(ansibleJob.id());
            // not if the final event was faster than this line: the row would never be removed
            if (this.runningOperationStore != null && this.serviceJobRuns.get(key) == jobRun) {
                this.runningOperationStore.save(jobRun);
            }
            LOG.info("Started ansible job [id='{}'] for {} of service instance [id='{}']", ansibleJob.id(),
                    jobRun.getCorrelationType(), jobRun.getServiceInstanceId());
        } catch (AnsibleJobRejectedException e) {
            if (e.isOutcomeUnknown()) {
                LOG.warn("{} of service instance [id='{}']: {}. The job may have been started; it is not submitted "
                                + "again, waiting for its job event.", jobRun.getCorrelationType(),
                        jobRun.getServiceInstanceId(), e.getMessage());
                return;
            }
            this.removeIfSame(key, jobRun);
            LOG.warn("{} of service instance [id='{}']: {}", jobRun.getCorrelationType(),
                    jobRun.getServiceInstanceId(), e.getMessage());
            throw AnsibleJobRejectionStatus.toResponseStatusException(e.getHttpStatus(), jobRun.getCorrelationType()
                    + " of service instance [id='" + jobRun.getServiceInstanceId() + "'] could not be started: "
                    + e.getMessage());
        } catch (RuntimeException e) {
            this.removeIfSame(key, jobRun);
            throw e;
        }
    }

    private static AnsibleActionDTO withExtraSecretRefs(AnsibleActionDTO dto, List<NamedSecretRef> extra) {
        if (extra == null || extra.isEmpty()) {
            return dto;
        }
        var refs = new ArrayList<NamedSecretRef>(dto.secretRefs() == null ? List.of() : dto.secretRefs());
        refs.addAll(extra);
        return new AnsibleActionDTO(dto.repo(), dto.ref(), dto.playbook(), dto.image(), dto.connectionTypes(), refs,
                dto.repoCredentialRef(), dto.tokenAccess(), dto.timeoutMinutes(), dto.resources());
    }

    /**
     * Removes and returns the run the event belongs to. Empty (event ignored) if no operation of the correlation is
     * running, e.g. a duplicate event or one after a restart, or if the event belongs to another ansible job than the
     * submitted one. Only one caller gets the run, so it is completed at most once.
     */
    public Optional<ServiceJobRun> claim(AnsibleJobEventMessage event) {
        var correlation = event.getCorrelation();
        if (correlation == null || correlation.type() == null || correlation.id() == null) {
            return Optional.empty();
        }
        var key = ServiceJobRun.key(correlation.type(), correlation.id());
        var jobRun = this.serviceJobRuns.get(key);
        if (jobRun == null) {
            LOG.warn("Ignoring ansible job event of job [id='{}']: no running {} operation of service instance [id='{}']",
                    event.getJobId(), correlation.type(), correlation.id());
            return Optional.empty();
        }
        var expectedJobId = jobRun.getAnsibleJobId();
        if (expectedJobId != null && !expectedJobId.equals(event.getJobId())) {
            LOG.debug("Ignoring ansible job event of job [id='{}'], {} of service instance [id='{}'] waits for job "
                    + "[id='{}']", event.getJobId(), correlation.type(), correlation.id(), expectedJobId);
            return Optional.empty();
        }
        if (!this.removeIfSame(key, jobRun)) {
            return Optional.empty();
        }
        return Optional.of(jobRun);
    }

    /** The running operation of the change request, if one is known (not after a restart). */
    public Optional<ServiceJobRun> findByChangeRequestId(UUID changeRequestId) {
        if (changeRequestId == null) {
            return Optional.empty();
        }
        return this.serviceJobRuns.values().stream()
                .filter(jobRun -> changeRequestId.equals(ServiceJobEventHandler.changeRequestIdOf(jobRun)))
                .findFirst();
    }

    /**
     * Status of an ansible job as the ansible_service knows it; empty if the job does not exist or is not visible
     * with the token.
     *
     * @throws AnsibleJobRejectedException if the ansible_service could not be asked
     */
    public Optional<org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus> jobStatus(String bearerToken,
                                                                                            UUID jobId) {
        return this.ansibleJobSubmitter.getJob(bearerToken, jobId).map(job -> job.status());
    }

    /** Whether any operation (deploy, update, undeploy, check) of the service instance is running. */
    public boolean isOperationRunning(UUID serviceInstanceId) {
        return this.serviceJobRuns.values().stream()
                .anyMatch(jobRun -> serviceInstanceId.equals(jobRun.getServiceInstanceId()));
    }

    /** The running operation with the key {@code <correlationType>:<serviceInstanceId>}. */
    public Optional<ServiceJobRun> find(String key) {
        return Optional.ofNullable(this.serviceJobRuns.get(key));
    }

    /**
     * Drops runs without result after the timeout sent with their job plus the stale grace period (runs without
     * submission time are dropped right away).
     */
    @Scheduled(fixedDelayString = "${service-management.deployment.stale-job-check-interval-ms:60000}",
            initialDelayString = "${service-management.deployment.stale-job-check-interval-ms:60000}")
    public void removeStaleJobs() {
        var now = this.clock.instant();
        for (var entry : this.serviceJobRuns.entrySet()) {
            var jobRun = entry.getValue();
            var submittedAt = jobRun.getSubmittedAt();
            if (submittedAt != null && submittedAt.plus(this.maxAge(jobRun)).isAfter(now)) {
                continue;
            }
            if (this.removeIfSame(entry.getKey(), jobRun)) {
                LOG.warn("Dropping stale {} operation of service instance [id='{}']: no job result received",
                        jobRun.getCorrelationType(), jobRun.getServiceInstanceId());
            }
        }
    }

    private Duration maxAge(ServiceJobRun jobRun) {
        var timeoutMinutes = jobRun.getTimeoutMinutes();
        return Duration.ofMinutes(timeoutMinutes != null ? timeoutMinutes : this.jobTimeoutInMinutes)
                .plus(this.staleGracePeriod);
    }

    /** Removes the entry only if it is still this very run (runs are data classes: compare by identity). */
    private boolean removeIfSame(String key, ServiceJobRun jobRun) {
        var removed = new boolean[1];
        this.serviceJobRuns.computeIfPresent(key, (k, current) -> {
            if (current == jobRun) {
                removed[0] = true;
                return null;
            }
            return current;
        });
        if (removed[0] && this.runningOperationStore != null) {
            this.runningOperationStore.delete(key);
        }
        return removed[0];
    }
}
