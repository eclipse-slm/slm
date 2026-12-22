package org.eclipse.slm.resource_management.features.cluster_capabilities.handler;

import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeMismatchException;
import org.eclipse.slm.resource_management.common.target_runtime.TargetRuntimeService;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobCancelResult;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectionStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.ArrayList;

/**
 * Submits the jobs of cluster operations to the ansible_service and keeps the running operations in memory until their
 * result arrives as job event (see {@link ClusterJobEventHandler}). Key is {@code <correlationType>:<clusterServiceId>},
 * so at most one operation per type runs on a cluster.
 *
 * <p>The running operations are not persisted: after a restart events for them are ignored, and only a single replica
 * of the resource management may consume the job events. Entries without result after the timeout sent with the job
 * (action timeout or configured default) plus the stale grace period
 * ({@code resource-management.clusters.stale-grace-minutes}, covering queue wait, repository fetch and image pull) are
 * dropped, so the map cannot grow unbounded; the operation is then failed like after a failed job. After a restart
 * the clusters that were still being created or deleted are set to FAILED.
 */
@Component
public class ClusterJobRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(ClusterJobRegistry.class);

    private final AnsibleJobSubmitter ansibleJobSubmitter;

    private final int jobTimeoutInMinutes;

    private final Duration staleGracePeriod;

    private final Clock clock;

    private final Map<String, ClusterJob> clusterJobs = new ConcurrentHashMap<>();

    /** Claimed jobs whose result is being taken over ({@link #completed}). */
    private final Map<String, ClusterJob> completing = new ConcurrentHashMap<>();

    private final int cancelWaitAttempts;

    private final Duration cancelPollInterval;

    /** Optional: without it (e.g. in unit tests) actions run with their own image. */
    private TargetRuntimeService targetRuntimeService;

    @Autowired(required = false)
    public void setTargetRuntimeService(TargetRuntimeService targetRuntimeService) {
        this.targetRuntimeService = targetRuntimeService;
    }

    @Autowired
    public ClusterJobRegistry(AnsibleJobSubmitter ansibleJobSubmitter,
                              @Value("${resource-management.capabilities.job-timeout-in-minutes:15}") int jobTimeoutInMinutes,
                              @Value("${resource-management.clusters.stale-grace-minutes:90}") int staleGraceMinutes,
                              @Value("${resource-management.clusters.cancel-wait-seconds:60}") int cancelWaitSeconds) {
        this(ansibleJobSubmitter, jobTimeoutInMinutes, staleGraceMinutes, Clock.systemUTC(),
                Math.max(1, cancelWaitSeconds), Duration.ofSeconds(1));
    }

    ClusterJobRegistry(AnsibleJobSubmitter ansibleJobSubmitter, int jobTimeoutInMinutes, int staleGraceMinutes,
                       Clock clock) {
        this(ansibleJobSubmitter, jobTimeoutInMinutes, staleGraceMinutes, clock, 3, Duration.ZERO);
    }

    /**
     * @param cancelWaitAttempts how often {@link #cancelRunningOperation} checks whether a canceled job has ended
     * @param cancelPollInterval pause between these checks
     */
    ClusterJobRegistry(AnsibleJobSubmitter ansibleJobSubmitter, int jobTimeoutInMinutes, int staleGraceMinutes,
                       Clock clock, int cancelWaitAttempts, Duration cancelPollInterval) {
        this.ansibleJobSubmitter = ansibleJobSubmitter;
        this.jobTimeoutInMinutes = jobTimeoutInMinutes;
        this.staleGracePeriod = Duration.ofMinutes(staleGraceMinutes);
        this.clock = clock;
        this.cancelWaitAttempts = cancelWaitAttempts;
        this.cancelPollInterval = cancelPollInterval;
    }

    /**
     * Registers the cluster job and submits {@code action} with correlation {@code (clusterJob.correlationType,
     * clusterServiceId)}. {@code supported_connection_types} (lowercase, sorted) is added to {@code vars}. The job is
     * registered before the submission, so an early event finds it; the returned ansible job id is stored afterwards.
     *
     * <p>{@code targets} are the target hosts of the job (cluster members with their groups, see
     * {@link ClusterTargets}). {@code secretOutputPath} ({@code <engine>/<path>}) is where the ansible_service writes
     * the secrets the playbook returns as {@code slm_secret_outputs}; {@code null} for none.
     *
     * <p>If the outcome of the submission is unknown, the entry is kept (a job event or the stale entry cleanup
     * decides) and the job is never submitted again.
     *
     * @throws TargetRuntimeMismatchException (409) if a target is not profiled yet (the probe is started then) or no
     *                                 image of the action fits all targets
     * @throws ResponseStatusException 409 if an operation of the same type is already running on the cluster; the
     *                                 status mapped by {@link AnsibleJobRejectionStatus} if the ansible_service rejected
     *                                 the job (the entry is removed then)
     */
    public void submit(ClusterJob clusterJob, JwtAuthenticationToken jwtAuthenticationToken, AnsibleAction action,
                       List<AnsibleJobTargetDTO> targets, Map<String, Object> vars, String secretOutputPath) {
        var key = clusterJob.getKey();
        var image = action.getImage();
        if (this.targetRuntimeService != null) {
            var selection = this.targetRuntimeService.selectOrProbe(action.getImage(), action.getImages(),
                    targets.stream().map(AnsibleJobTargetDTO::resourceId).distinct().toList(), jwtAuthenticationToken);
            if (!selection.isRunnable()) {
                throw new TargetRuntimeMismatchException(clusterJob.getCorrelationType() + " of cluster [id='"
                        + clusterJob.getClusterServiceId() + "']", selection);
            }
            image = selection.image();
        }
        var actionDto = action.toDto(this.jobTimeoutInMinutes, image);
        clusterJob.setSubmittedAt(this.clock.instant());
        clusterJob.setTimeoutMinutes(actionDto.timeoutMinutes());
        clusterJob.setAnsibleJobId(null);
        if (this.clusterJobs.putIfAbsent(key, clusterJob) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cluster [id='" + clusterJob.getClusterServiceId()
                    + "'] has a running operation " + clusterJob.getCorrelationType());
        }

        var jobVars = new HashMap<>(vars);
        jobVars.put("supported_connection_types", actionDto.connectionTypes().stream().sorted().toList());
        var correlation = new JobCorrelation(clusterJob.getCorrelationType(), clusterJob.getClusterServiceId());
        try {
            var token = KeycloakTokenUtil.getToken(jwtAuthenticationToken);
            var onBehalfOf = DelayedJobToken.onBehalfOf(jwtAuthenticationToken);
            var ansibleJob = onBehalfOf == null
                    ? this.ansibleJobSubmitter.submitToTargets(token, actionDto, targets, null, jobVars, Map.of(),
                            correlation, secretOutputPath)
                    : this.ansibleJobSubmitter.submitToTargets(token, actionDto, targets, null, jobVars, Map.of(),
                            correlation, secretOutputPath, onBehalfOf);
            clusterJob.setAnsibleJobId(ansibleJob.id());
            LOG.info("Started ansible job [id='{}'] for {} of cluster [id='{}']", ansibleJob.id(),
                    clusterJob.getCorrelationType(), clusterJob.getClusterServiceId());
        } catch (AnsibleJobRejectedException e) {
            if (e.isOutcomeUnknown()) {
                LOG.warn("{} of cluster [id='{}']: {}. The job may have been started; it is not submitted again, "
                                + "waiting for its job event.", clusterJob.getCorrelationType(),
                        clusterJob.getClusterServiceId(), e.getMessage());
                return;
            }
            this.clusterJobs.remove(key, clusterJob);
            LOG.warn("{} of cluster [id='{}']: {}", clusterJob.getCorrelationType(), clusterJob.getClusterServiceId(),
                    e.getMessage());
            throw AnsibleJobRejectionStatus.toResponseStatusException(e.getHttpStatus(), clusterJob.getCorrelationType()
                    + " of cluster [id='" + clusterJob.getClusterServiceId() + "'] could not be started: " + e.getMessage());
        } catch (RuntimeException e) {
            this.clusterJobs.remove(key, clusterJob);
            throw e;
        }
    }

    /**
     * Removes and returns the cluster job the event belongs to. Empty (event ignored) if no operation of the
     * correlation is running, e.g. a duplicate event or one after a restart, or if the event belongs to another ansible
     * job than the submitted one. Only one caller gets the job, so it is completed at most once.
     */
    public Optional<ClusterJob> claim(AnsibleJobEventMessage event) {
        var correlation = event.getCorrelation();
        if (correlation == null || correlation.type() == null || correlation.id() == null) {
            return Optional.empty();
        }
        var key = ClusterJob.key(correlation.type(), correlation.id());
        var clusterJob = this.clusterJobs.get(key);
        if (clusterJob == null) {
            LOG.warn("Ignoring ansible job event of job [id='{}']: no running {} operation of cluster [id='{}']",
                    event.getJobId(), correlation.type(), correlation.id());
            return Optional.empty();
        }
        var expectedJobId = clusterJob.getAnsibleJobId();
        if (expectedJobId != null && !expectedJobId.equals(event.getJobId())) {
            LOG.debug("Ignoring ansible job event of job [id='{}'], {} of cluster [id='{}'] waits for job [id='{}']",
                    event.getJobId(), correlation.type(), correlation.id(), expectedJobId);
            return Optional.empty();
        }
        this.completing.put(key, clusterJob);
        if (!this.clusterJobs.remove(key, clusterJob)) {
            this.completing.remove(key, clusterJob);
            return Optional.empty();
        }
        return Optional.of(clusterJob);
    }

    /** The result of a job returned by {@link #claim} was taken over, or that failed. */
    public void completed(ClusterJob clusterJob) {
        this.completing.remove(clusterJob.getKey(), clusterJob);
    }

    /** Whether the operation runs or its result is not yet visible at the cluster. */
    public boolean isUnfinished(String clusterServiceId, String correlationType) {
        var key = ClusterJob.key(correlationType, clusterServiceId);
        // in this order: a claimed job is in the second map before it leaves the first
        return this.clusterJobs.containsKey(key) || this.completing.containsKey(key);
    }

    /** Whether one of the operations of the given correlation types is running on the cluster. */
    public boolean isRunning(String clusterServiceId, String... correlationTypes) {
        for (var correlationType : correlationTypes) {
            if (this.clusterJobs.containsKey(ClusterJob.key(correlationType, clusterServiceId))) {
                return true;
            }
        }
        return false;
    }

    /** The running cluster job with the key {@code <correlationType>:<clusterServiceId>}. */
    public Optional<ClusterJob> find(String key) {
        return Optional.ofNullable(this.clusterJobs.get(key));
    }

    /**
     * Cancels the running operation of one of the given correlation types on the cluster, waits until its job has
     * ended and takes the operation out of the registry, so its late job event is ignored and the operation is
     * neither completed nor failed. Used before a cluster is deleted: the UNINSTALL job must not run on the members
     * while the canceled job still changes them.
     *
     * <p>Only the user who started the job and admins may cancel it. Waits up to
     * {@code resource-management.clusters.cancel-wait-seconds} for the end of the job.
     *
     * @return the canceled operation; empty if none of these types was running
     * @throws ResponseStatusException 409 if the operation cannot be canceled by this user, its job is still being
     *                                 submitted, or it has not ended within the wait time (it is canceled though,
     *                                 so a later delete succeeds); the status mapped by
     *                                 {@link AnsibleJobRejectionStatus} if the ansible_service failed
     */
    public Optional<ClusterJob> cancelRunningOperation(String clusterServiceId, String userToken,
                                                       String... correlationTypes) {
        for (var correlationType : correlationTypes) {
            var key = ClusterJob.key(correlationType, clusterServiceId);
            var clusterJob = this.clusterJobs.get(key);
            if (clusterJob == null) {
                continue;
            }
            var ansibleJobId = clusterJob.getAnsibleJobId();
            if (ansibleJobId == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, correlationType + " of cluster [id='"
                        + clusterServiceId + "'] is being started, try again in a moment");
            }
            // before the cancel: the job event of the canceled job may be handled before this method has removed it
            clusterJob.setCanceledByDelete(true);
            try {
                var result = this.ansibleJobSubmitter.cancel(userToken, ansibleJobId);
                if (result == AnsibleJobCancelResult.NOT_FOUND) {
                    clusterJob.setCanceledByDelete(false);
                    throw new ResponseStatusException(HttpStatus.CONFLICT, correlationType + " of cluster [id='"
                            + clusterServiceId + "'] was started by another user: only that user or an admin can "
                            + "delete the cluster before it has finished");
                }
                LOG.info("{} of cluster [id='{}']: cancel of ansible job [id='{}'] requested ({})", correlationType,
                        clusterServiceId, ansibleJobId, result);
                if (!this.waitUntilEnded(userToken, ansibleJobId)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, correlationType + " of cluster [id='"
                            + clusterServiceId + "'] is being canceled, try again when it has ended");
                }
            } catch (AnsibleJobRejectedException e) {
                clusterJob.setCanceledByDelete(false);
                throw AnsibleJobRejectionStatus.toResponseStatusException(e.getHttpStatus(), correlationType
                        + " of cluster [id='" + clusterServiceId + "'] could not be canceled: " + e.getMessage());
            }
            this.clusterJobs.remove(key, clusterJob);
            LOG.info("{} of cluster [id='{}'] canceled: ansible job [id='{}'] has ended", correlationType,
                    clusterServiceId, ansibleJobId);
            return Optional.of(clusterJob);
        }
        return Optional.empty();
    }

    /** Whether the job has ended (or is not visible any more) within the cancel wait time. */
    private boolean waitUntilEnded(String userToken, UUID ansibleJobId) {
        for (int attempt = 0; attempt < this.cancelWaitAttempts; attempt++) {
            var job = this.ansibleJobSubmitter.getJob(userToken, ansibleJobId);
            if (job.isEmpty() || job.get().status() == null || job.get().status().isFinal()) {
                return true;
            }
            try {
                Thread.sleep(this.cancelPollInterval.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /**
     * Takes cluster jobs without result out of the registry after the timeout sent with their job plus the stale grace
     * period (entries without submission time right away). Called periodically by {@link ClusterJobEventHandler},
     * which fails the operations.
     *
     * @return the removed cluster jobs; each is returned by one caller only
     */
    public List<ClusterJob> removeStaleClusterJobs() {
        var now = this.clock.instant();
        var removed = new ArrayList<ClusterJob>();
        for (var entry : this.clusterJobs.entrySet()) {
            var clusterJob = entry.getValue();
            var submittedAt = clusterJob.getSubmittedAt();
            if (submittedAt != null && submittedAt.plus(this.maxAge(clusterJob)).isAfter(now)) {
                continue;
            }
            if (this.clusterJobs.remove(entry.getKey(), clusterJob)) {
                LOG.warn("Dropping stale {} operation of cluster [id='{}']: no job result received",
                        clusterJob.getCorrelationType(), clusterJob.getClusterServiceId());
                removed.add(clusterJob);
            }
        }
        return removed;
    }

    private Duration maxAge(ClusterJob clusterJob) {
        var timeoutMinutes = clusterJob.getTimeoutMinutes();
        return Duration.ofMinutes(timeoutMinutes != null ? timeoutMinutes : this.jobTimeoutInMinutes)
                .plus(this.staleGracePeriod);
    }
}
