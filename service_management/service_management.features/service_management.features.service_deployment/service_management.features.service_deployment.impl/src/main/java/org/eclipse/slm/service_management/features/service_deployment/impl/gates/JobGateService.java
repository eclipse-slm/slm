package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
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

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeControlGuard;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ServiceOperation;
import org.springframework.dao.OptimisticLockingFailureException;
import org.eclipse.slm.common.access.UserContext;
import java.time.Clock;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Entry of the production window for service jobs. The handlers ask {@link #gate} before they build a job: if the
 * resource has a window (kept by the resource management, see {@link ProductionWindows})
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

    private final ProductionWindows productionWindows;
    private final GatedServiceJobJpaRepository gatedJobRepository;
    private final JobGateEventMessageSender eventSender;
    private final List<JobGateBypass> bypasses;
    private final List<GatedJobLifecycle> lifecycles;
    private final Clock clock;

    private ChangeControlGuard changeControlGuard;

    @Autowired
    public JobGateService(ProductionWindows productionWindows, GatedServiceJobJpaRepository gatedJobRepository,
                          JobGateEventMessageSender eventSender, List<JobGateBypass> bypasses,
                          List<GatedJobLifecycle> lifecycles) {
        this(productionWindows, gatedJobRepository, eventSender, bypasses, lifecycles, Clock.systemUTC());
    }

    JobGateService(ProductionWindows productionWindows, GatedServiceJobJpaRepository gatedJobRepository,
                   JobGateEventMessageSender eventSender, List<JobGateBypass> bypasses,
                   List<GatedJobLifecycle> lifecycles, Clock clock) {
        this.lifecycles = lifecycles;
        this.productionWindows = productionWindows;
        this.gatedJobRepository = gatedJobRepository;
        this.eventSender = eventSender;
        this.bypasses = bypasses;
        this.clock = clock;
    }

    /** Optional: without the change requests module there is no change control. */
    @Autowired(required = false)
    public void setChangeControlGuard(ChangeControlGuard changeControlGuard) {
        this.changeControlGuard = changeControlGuard;
    }

    /**
     * Call on the thread of the request, after the access of the caller to the instance was checked and before the job
     * is built. Checks change control and roles of the caller first ({@link ChangeControlGuard}), so a job that waits
     * was authorised like one that starts right away.
     *
     * @param onBehalfOf      user the caller acts for (system callers), else null: the caller itself
     * @param changeRequestId change request that authorised the job, or null
     * @param fill            sets the job specific fields of the intent (version, options, reason) before it is stored
     * @return the waiting job, or empty if the caller shall run the job now
     * @throws ResponseStatusException 409 if an update or deployment of the instance already waits, 503 if the resource
     *                                 management does not tell the state of the window (the job is not started then)
     */
    public Optional<GatedServiceJob> gate(GatedJobType type, UUID resourceId, UUID serviceInstanceId,
                                          String onBehalfOf, UUID changeRequestId, JwtAuthenticationToken jwt,
                                          Consumer<GatedServiceJob> fill) {
        // Change control and roles first, on the thread of the request with the caller's authentication: a waiting
        // job starts later without the caller's authentication, so nothing may be stored or replaced before this
        var intent = new GatedServiceJob();
        fill.accept(intent);
        this.checkChangeControl(type, resourceId, serviceInstanceId, intent.getServiceOfferingVersionId());

        var window = resourceId == null ? null : this.windowOf(resourceId);
        var hasWindow = window != null && window.hasWindow();
        var requestedBy = onBehalfOf != null ? onBehalfOf : KeycloakTokenUtil.getUserUuid(jwt).toString();
        if (hasWindow) {
            var request = new GatedJobRequest(type, resourceId, serviceInstanceId, changeRequestId);
            for (var bypass : this.bypasses) {
                var reason = bypass.bypassReason(request);
                if (reason != null) {
                    // the job starts now, so jobs of the instance that still wait must not run after it
                    if (serviceInstanceId != null) {
                        this.cancelWaitingJobsOfInstance(serviceInstanceId, "Replaced by " + type + " that skips the "
                                + "production window");
                    }
                    var job = this.newJob(type, resourceId, serviceInstanceId, requestedBy, changeRequestId, fill);
                    LOG.warn("Production window of resource [id='{}'] skipped for {} of instance [id='{}'] requested by '{}': {}",
                            resourceId, type, serviceInstanceId, requestedBy, reason);
                    this.eventSender.send(job, JobGateEventType.GATE_BYPASSED, reason);
                    return Optional.empty();
                }
            }
        }
        if (serviceInstanceId != null) {
            this.handleWaitingJobsOfInstance(type, serviceInstanceId, changeRequestId, jwt);
        }
        if (!hasWindow) {
            return Optional.empty();
        }
        if (window.open()) {
            LOG.info("Production window of resource [id='{}'] open, {} starts now", resourceId, type);
            return Optional.empty();
        }
        var now = this.clock.instant();
        var job = this.newJob(type, resourceId, serviceInstanceId, requestedBy, changeRequestId, fill);
        job.setProfileId(window.profileId());
        job.setPollIntervalSeconds(window.pollIntervalSeconds());
        job.setState(GatedJobState.WAITING);
        job.setCreated(Date.from(now));
        job.setDeadline(Date.from(now.plus(Duration.ofMinutes(window.timeoutMinutes()))));
        job.setLastEvaluatedAt(Date.from(now));
        job.setLastEvaluation(window.detail());
        job.setNextWindowStart(window.nextWindowStart() == null ? null : Date.from(window.nextWindowStart()));
        var saved = this.gatedJobRepository.save(job);
        LOG.info("{} of instance [id='{}'] waits for the production window of resource [id='{}'] as gated job [id='{}']: {}",
                type, serviceInstanceId, resourceId, saved.getId(), window.detail());
        this.eventSender.send(saved, JobGateEventType.GATE_WAITING, window.detail());
        return Optional.of(saved);
    }

    /**
     * Records that a job of the core skips the production window on purpose (e.g. the automatic rollback after a failed
     * post-deployment check), if the resource has one: logged and sent as GATE_BYPASSED with the reason. Waiting jobs
     * of the instance are left alone.
     */
    public void recordBypass(GatedJobType type, UUID resourceId, UUID serviceInstanceId, String onBehalfOf,
                             UUID changeRequestId, String reason) {
        if (resourceId == null) {
            return;
        }
        try {
            if (!this.productionWindows.stateOf(resourceId).hasWindow()) {
                return;
            }
        } catch (ProductionWindows.UnavailableException e) {
            // The job runs anyway: better a record too much than a skipped window without one
            reason = reason + " (state of the production window unknown)";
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
        try {
            return Optional.of(this.finish(job.get(), GatedJobState.CANCELLED, cancelledBy,
                    JobGateEventType.GATE_CANCELLED, "Cancelled by " + cancelledBy));
        } catch (OptimisticLockingFailureException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + gatedJobId
                    + "' is starting or changed meanwhile, only waiting jobs can be cancelled");
        }
    }

    private ProductionWindowState windowOf(UUID resourceId) {
        try {
            return this.productionWindows.stateOf(resourceId);
        } catch (ProductionWindows.UnavailableException e) {
            LOG.warn("Job on resource [id='{}'] refused: {}", resourceId, e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The production window of resource '"
                    + resourceId + "' could not be checked, the job was not started; try again later");
        }
    }

    private GatedServiceJob newJob(GatedJobType type, UUID resourceId, UUID serviceInstanceId, String requestedBy,
                                   UUID changeRequestId, Consumer<GatedServiceJob> fill) {
        var job = new GatedServiceJob();
        job.setType(type);
        job.setResourceId(resourceId);
        job.setServiceInstanceId(serviceInstanceId);
        job.setRequestedBy(requestedBy);
        job.setChangeRequestId(changeRequestId);
        fill.accept(job);
        return job;
    }

    /**
     * Checks that the caller may change waiting jobs of the instance (cancel): the roles needed to start a rollback of
     * it (agents and devices never, persons need slm-operator); change control itself does not refuse it.
     */
    public void checkMayChangeJobsOf(GatedServiceJob job) {
        this.checkChangeControl(GatedJobType.ROLLBACK, job.getResourceId(), job.getServiceInstanceId(), null);
    }

    private void checkChangeControl(GatedJobType type, UUID resourceId, UUID serviceInstanceId, UUID versionId) {
        if (this.changeControlGuard == null) {
            return;
        }
        var action = switch (type) {
            case DEPLOY -> ChangeRequestAction.DEPLOY;
            case UPDATE -> ChangeRequestAction.UPDATE;
            case ROLLBACK -> ChangeRequestAction.ROLLBACK;
            case UNDEPLOY -> ChangeRequestAction.UNDEPLOY;
        };
        this.changeControlGuard.check(new ServiceOperation(action, resourceId, serviceInstanceId, versionId));
    }

    private void cancelWaitingJobsOfInstance(UUID serviceInstanceId, String detail) {
        this.cancelWaitingJobs(this.gatedJobRepository.findByServiceInstanceIdAndState(serviceInstanceId,
                GatedJobState.WAITING), "replaced", detail);
    }

    private void handleWaitingJobsOfInstance(GatedJobType type, UUID serviceInstanceId, UUID changeRequestId,
                                             JwtAuthenticationToken jwt) {
        var waiting = this.gatedJobRepository.findByServiceInstanceIdAndState(serviceInstanceId, GatedJobState.WAITING);
        if (waiting.isEmpty()) {
            return;
        }
        if (type == GatedJobType.ROLLBACK || type == GatedJobType.UNDEPLOY) {
            // Replacing the job of an approved change request fails that change request: same rule as for cancel
            // (admins, or a job that is itself part of a change request)
            var ofChangeRequest = waiting.stream().filter(j -> j.getChangeRequestId() != null).findFirst();
            if (ofChangeRequest.isPresent() && changeRequestId == null && !isAdmin(jwt)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The " + ofChangeRequest.get().getType()
                        + " of change request '" + ofChangeRequest.get().getChangeRequestId() + "' waits for the "
                        + "production window of service instance '" + serviceInstanceId + "' (gated job '"
                        + ofChangeRequest.get().getId() + "'); only an administrator can replace it");
            }
            this.cancelWaitingJobs(waiting, "replaced by " + type, "Replaced by " + type + " of the instance");
            return;
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "A " + waiting.get(0).getType()
                + " of service instance '" + serviceInstanceId + "' waits for the production window (gated job '"
                + waiting.get(0).getId() + "'); cancel it first");
    }

    private static boolean isAdmin(JwtAuthenticationToken jwt) {
        try {
            return jwt != null && UserContext.fromJwt(jwt).isAdmin();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Cancels waiting jobs; 409 if one is being started meanwhile (claimed by the runner). */
    private void cancelWaitingJobs(List<GatedServiceJob> jobs, String cancelledBy, String detail) {
        for (var job : jobs) {
            try {
                this.finish(job, GatedJobState.CANCELLED, cancelledBy, JobGateEventType.GATE_CANCELLED, detail);
            } catch (OptimisticLockingFailureException e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Gated job '" + job.getId() + "' of the "
                        + "service instance is being started; try again when it has started");
            }
        }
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
