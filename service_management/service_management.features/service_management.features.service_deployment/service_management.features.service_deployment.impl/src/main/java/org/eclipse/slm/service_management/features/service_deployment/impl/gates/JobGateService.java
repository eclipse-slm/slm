package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobRequest;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobLifecycle;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateBypass;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Entry of the production window for service jobs. The handlers ask {@link #gate} before they build a job: if the
 * resource has a window ({@link org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAssignment})
 * that is closed now, the intent is stored as {@link GatedServiceJob} (WAITING) and the handler does not run the job;
 * {@link GatedJobRunner} starts it when the window opens. Without window, with an open window or with a
 * {@link JobGateBypass} the handler runs the job right away, as before.
 *
 * <p>Per instance at most one job waits: an update or deployment is refused (409) while one waits, a rollback or
 * undeployment replaces (cancels) it.
 */
@Component
public class JobGateService {

    private static final Logger LOG = LoggerFactory.getLogger(JobGateService.class);

    private final JobGateAssignmentJpaRepository assignmentRepository;
    private final JobGateProfileJpaRepository profileRepository;
    private final GatedServiceJobJpaRepository gatedJobRepository;
    private final JobGateEvaluator evaluator;
    private final JobGateEventMessageSender eventSender;
    private final List<JobGateBypass> bypasses;
    private final List<GatedJobLifecycle> lifecycles;
    private final Clock clock;

    @Autowired
    public JobGateService(JobGateAssignmentJpaRepository assignmentRepository,
                          JobGateProfileJpaRepository profileRepository,
                          GatedServiceJobJpaRepository gatedJobRepository, JobGateEvaluator evaluator,
                          JobGateEventMessageSender eventSender, List<JobGateBypass> bypasses,
                          List<GatedJobLifecycle> lifecycles) {
        this(assignmentRepository, profileRepository, gatedJobRepository, evaluator, eventSender, bypasses,
                lifecycles, Clock.systemUTC());
    }

    JobGateService(JobGateAssignmentJpaRepository assignmentRepository, JobGateProfileJpaRepository profileRepository,
                   GatedServiceJobJpaRepository gatedJobRepository, JobGateEvaluator evaluator,
                   JobGateEventMessageSender eventSender, List<JobGateBypass> bypasses,
                   List<GatedJobLifecycle> lifecycles, Clock clock) {
        this.lifecycles = lifecycles;
        this.assignmentRepository = assignmentRepository;
        this.profileRepository = profileRepository;
        this.gatedJobRepository = gatedJobRepository;
        this.evaluator = evaluator;
        this.eventSender = eventSender;
        this.bypasses = bypasses;
        this.clock = clock;
    }

    /**
     * Call on the thread of the request, after the rights of the caller were checked and before the job is built.
     *
     * @param onBehalfOf      user the caller acts for (system callers), else null: the caller itself
     * @param changeRequestId change request that authorised the job, or null
     * @param fill            sets the job specific fields of the intent (version, options, reason) before it is stored
     * @return the waiting job, or empty if the caller shall run the job now
     * @throws ResponseStatusException 409 if an update or deployment of the instance already waits
     */
    public Optional<GatedServiceJob> gate(GatedJobType type, UUID resourceId, UUID serviceInstanceId,
                                          String onBehalfOf, UUID changeRequestId, JwtAuthenticationToken jwt,
                                          Consumer<GatedServiceJob> fill) {
        if (serviceInstanceId != null) {
            this.handleWaitingJobsOfInstance(type, serviceInstanceId);
        }
        if (resourceId == null) {
            return Optional.empty();
        }
        var assignment = this.assignmentRepository.findById(resourceId);
        if (assignment.isEmpty()) {
            return Optional.empty();
        }
        var profile = this.profileRepository.findById(assignment.get().getProfileId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Production window profile '"
                        + assignment.get().getProfileId() + "' of resource '" + resourceId + "' does not exist"));

        var requestedBy = onBehalfOf != null ? onBehalfOf : KeycloakTokenUtil.getUserUuid(jwt).toString();
        var job = new GatedServiceJob();
        job.setType(type);
        job.setResourceId(resourceId);
        job.setServiceInstanceId(serviceInstanceId);
        job.setRequestedBy(requestedBy);
        job.setChangeRequestId(changeRequestId);
        job.setProfileId(profile.getId());
        fill.accept(job);

        var request = new GatedJobRequest(type, resourceId, serviceInstanceId, changeRequestId);
        for (var bypass : this.bypasses) {
            var reason = bypass.bypassReason(request);
            if (reason != null) {
                LOG.warn("Production window of resource [id='{}'] skipped for {} of instance [id='{}'] requested by '{}': {}",
                        resourceId, type, serviceInstanceId, requestedBy, reason);
                this.eventSender.send(job, JobGateEventType.GATE_BYPASSED, reason);
                return Optional.empty();
            }
        }

        var evaluation = this.evaluator.evaluate(resourceId, profile);
        if (evaluation.open()) {
            LOG.info("Production window of resource [id='{}'] open, {} starts now", resourceId, type);
            return Optional.empty();
        }
        var now = this.clock.instant();
        job.setState(GatedJobState.WAITING);
        job.setCreated(Date.from(now));
        job.setDeadline(Date.from(now.plus(Duration.ofMinutes(profile.getTimeoutMinutes()))));
        job.setLastEvaluatedAt(Date.from(now));
        job.setLastEvaluation(evaluation.detail());
        job.setNextWindowStart(evaluation.nextWindowStart() == null ? null : Date.from(evaluation.nextWindowStart()));
        var saved = this.gatedJobRepository.save(job);
        LOG.info("{} of instance [id='{}'] waits for the production window of resource [id='{}'] as gated job [id='{}']: {}",
                type, serviceInstanceId, resourceId, saved.getId(), evaluation.detail());
        this.eventSender.send(saved, JobGateEventType.GATE_WAITING, evaluation.detail());
        return Optional.of(saved);
    }

    /**
     * Records that a job of the core skips the production window on purpose (e.g. the automatic rollback after a failed
     * post-deployment check), if the resource has one: logged and sent as GATE_BYPASSED with the reason. Waiting jobs
     * of the instance are left alone.
     */
    public void recordBypass(GatedJobType type, UUID resourceId, UUID serviceInstanceId, String onBehalfOf,
                             UUID changeRequestId, String reason) {
        if (resourceId == null || !this.assignmentRepository.existsById(resourceId)) {
            return;
        }
        var job = new GatedServiceJob();
        job.setType(type);
        job.setResourceId(resourceId);
        job.setServiceInstanceId(serviceInstanceId);
        job.setRequestedBy(onBehalfOf != null ? onBehalfOf : "system");
        job.setChangeRequestId(changeRequestId);
        LOG.warn("Production window of resource [id='{}'] skipped for {} of instance [id='{}']: {}",
                resourceId, type, serviceInstanceId, reason);
        this.eventSender.send(job, JobGateEventType.GATE_BYPASSED, reason);
    }

    /**
     * Cancels a waiting job.
     *
     * @return the job, or empty if it does not exist
     * @throws ResponseStatusException 409 if it does not wait (anymore)
     */
    public Optional<GatedServiceJob> cancel(UUID gatedJobId, String cancelledBy) {
        var job = this.gatedJobRepository.findById(gatedJobId);
        if (job.isEmpty()) {
            return Optional.empty();
        }
        if (job.get().getState() != GatedJobState.WAITING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + gatedJobId + "' is "
                    + job.get().getState() + ", only waiting jobs can be cancelled");
        }
        return Optional.of(this.finish(job.get(), GatedJobState.CANCELLED, cancelledBy, JobGateEventType.GATE_CANCELLED,
                "Cancelled by " + cancelledBy));
    }

    private void handleWaitingJobsOfInstance(GatedJobType type, UUID serviceInstanceId) {
        var waiting = this.gatedJobRepository.findByServiceInstanceIdAndState(serviceInstanceId, GatedJobState.WAITING);
        if (waiting.isEmpty()) {
            return;
        }
        if (type == GatedJobType.ROLLBACK || type == GatedJobType.UNDEPLOY) {
            for (var job : waiting) {
                this.finish(job, GatedJobState.CANCELLED, "replaced by " + type, JobGateEventType.GATE_CANCELLED,
                        "Replaced by " + type + " of the instance");
            }
            return;
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "A " + waiting.get(0).getType()
                + " of service instance '" + serviceInstanceId + "' waits for the production window (gated job '"
                + waiting.get(0).getId() + "'); cancel it first");
    }

    GatedServiceJob finish(GatedServiceJob job, GatedJobState state, String cancelledBy, JobGateEventType event,
                           String detail) {
        job.setState(state);
        job.setFinishedAt(Date.from(this.clock.instant()));
        if (state == GatedJobState.CANCELLED) {
            job.setCancelledBy(cancelledBy);
        }
        if (state == GatedJobState.FAILED || state == GatedJobState.TIMED_OUT) {
            job.setFailure(detail);
        }
        var saved = this.gatedJobRepository.save(job);
        LOG.info("Gated job [id='{}'] {}: {}", job.getId(), state, detail);
        this.eventSender.send(saved, event, detail);
        if (state != GatedJobState.STARTED) {
            for (var lifecycle : this.lifecycles) {
                try {
                    lifecycle.onEndedWithoutStart(saved);
                } catch (RuntimeException e) {
                    LOG.warn("{} failed for gated job [id='{}'] ({})", lifecycle.getClass().getSimpleName(),
                            job.getId(), e.getClass().getSimpleName());
                }
            }
        }
        return saved;
    }
}
