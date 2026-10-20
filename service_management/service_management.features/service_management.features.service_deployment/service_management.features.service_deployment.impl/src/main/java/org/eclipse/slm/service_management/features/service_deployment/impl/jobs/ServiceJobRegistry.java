package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobSubmitter;
import org.eclipse.slm.resource_management.common.exceptions.AnsibleJobRejectionStatus;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Submits the jobs of service operations (deploy / update / undeploy) to the ansible_service and keeps the running
 * operations in memory until their result arrives as job event (see {@link ServiceJobEventHandler}). Key is
 * {@code <correlationType>:<serviceInstanceId>}, so at most one operation per type runs for a service instance.
 *
 * <p>Like before with AWX, the running operations are not persisted: after a restart events for them are ignored.
 * Entries without result after the job timeout plus {@link #STALE_JOB_GRACE_PERIOD} are dropped, so the map cannot grow
 * unbounded.
 */
@Component
public class ServiceJobRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceJobRegistry.class);

    static final Duration STALE_JOB_GRACE_PERIOD = Duration.ofMinutes(5);

    private final AnsibleJobSubmitter ansibleJobSubmitter;

    private final int jobTimeoutInMinutes;

    private final Map<String, ServiceJobRun> serviceJobRuns = new ConcurrentHashMap<>();

    public ServiceJobRegistry(AnsibleJobSubmitter ansibleJobSubmitter,
                              @Value("${service-management.deployment.job-timeout-in-minutes:15}") int jobTimeoutInMinutes) {
        this.ansibleJobSubmitter = ansibleJobSubmitter;
        this.jobTimeoutInMinutes = jobTimeoutInMinutes;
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
        var key = jobRun.getKey();
        jobRun.setSubmittedAt(Instant.now());
        jobRun.setAnsibleJobId(null);
        if (this.serviceJobRuns.putIfAbsent(key, jobRun) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Service instance [id='"
                    + jobRun.getServiceInstanceId() + "'] has a running operation " + jobRun.getCorrelationType());
        }

        var actionDto = action.toDto(this.jobTimeoutInMinutes);
        var jobVars = new HashMap<>(vars);
        jobVars.put("supported_connection_types", actionDto.connectionTypes().stream().sorted().toList());
        var correlation = new JobCorrelation(jobRun.getCorrelationType(), jobRun.getServiceInstanceId().toString());
        try {
            var ansibleJob = this.ansibleJobSubmitter.submit(userToken, actionDto, resourceId, serviceName, jobVars,
                    Map.of(), correlation);
            jobRun.setAnsibleJobId(ansibleJob.id());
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

    /** The running operation with the key {@code <correlationType>:<serviceInstanceId>}. */
    public Optional<ServiceJobRun> find(String key) {
        return Optional.ofNullable(this.serviceJobRuns.get(key));
    }

    /** Drops runs without result after the job timeout plus {@link #STALE_JOB_GRACE_PERIOD}. */
    @Scheduled(fixedDelayString = "${service-management.deployment.stale-job-check-interval-ms:60000}",
            initialDelayString = "${service-management.deployment.stale-job-check-interval-ms:60000}")
    public void removeStaleJobs() {
        this.removeStaleJobs(Instant.now());
    }

    void removeStaleJobs(Instant now) {
        var maxAge = Duration.ofMinutes(this.jobTimeoutInMinutes).plus(STALE_JOB_GRACE_PERIOD);
        for (var entry : this.serviceJobRuns.entrySet()) {
            var jobRun = entry.getValue();
            var submittedAt = jobRun.getSubmittedAt();
            if (submittedAt != null && submittedAt.plus(maxAge).isAfter(now)) {
                continue;
            }
            if (this.removeIfSame(entry.getKey(), jobRun)) {
                LOG.warn("No result of ansible job [id='{}'] for {} of service instance [id='{}'] after {} minutes, "
                                + "dropping the operation", jobRun.getAnsibleJobId(), jobRun.getCorrelationType(),
                        jobRun.getServiceInstanceId(), maxAge.toMinutes());
            }
        }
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
        return removed[0];
    }
}
