package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import java.util.concurrent.Callable;
import org.eclipse.slm.resource_management.common.jobguard.DelayedJobToken;
import org.eclipse.slm.resource_management.common.jobguard.ChangeControlClient;
import org.eclipse.slm.resource_management.common.jobguard.RequesterRights;
import org.eclipse.slm.resource_management.common.jobguard.ResourceChangeApprovals;
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;
import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;
import org.eclipse.slm.resource_management.features.production_windows.ProductionWindows;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Starts the waiting {@link GatedResourceJob}s when all their windows are open (looked at every
 * {@code resource-management.production-windows.tick-ms}, default 10 s). Assumes one replica of the resource
 * management, like the registry of the cluster jobs.
 */
@Component
public class GatedResourceJobRunner {

    private static final Logger LOG = LoggerFactory.getLogger(GatedResourceJobRunner.class);

    private final GatedResourceJobJpaRepository repository;
    private final ResourceJobGate gate;
    private final ProductionWindows productionWindows;
    private final ChangeControlClient changeControlClient;
    private final ResourceChangeApprovals approvals;
    private final RequesterRights requesterRights;
    private final Callable<JwtAuthenticationToken> serviceAccount;
    private final Map<ResourceJobKind, GatedResourceJobHandler> handlers = new EnumMap<>(ResourceJobKind.class);
    private final Clock clock;

    @Autowired
    public GatedResourceJobRunner(GatedResourceJobJpaRepository repository, ResourceJobGate gate,
                                  ProductionWindows productionWindows, ChangeControlClient changeControlClient,
                                  ResourceChangeApprovals approvals, RequesterRights requesterRights,
                                  KeycloakServiceClient keycloakServiceClient,
                                  List<GatedResourceJobHandler> handlers) {
        this(repository, gate, productionWindows, changeControlClient, approvals, requesterRights,
                keycloakServiceClient::getJwtAuthentication, handlers, Clock.systemUTC());
    }

    GatedResourceJobRunner(GatedResourceJobJpaRepository repository, ResourceJobGate gate,
                           ProductionWindows productionWindows, ChangeControlClient changeControlClient,
                           ResourceChangeApprovals approvals, RequesterRights requesterRights,
                           Callable<JwtAuthenticationToken> serviceAccount,
                           List<GatedResourceJobHandler> handlers, Clock clock) {
        this.repository = repository;
        this.gate = gate;
        this.productionWindows = productionWindows;
        this.changeControlClient = changeControlClient;
        this.approvals = approvals;
        this.requesterRights = requesterRights;
        this.serviceAccount = serviceAccount;
        handlers.forEach(handler -> handler.kinds().forEach(kind -> this.handlers.put(kind, handler)));
        this.clock = clock;
    }

    /** A job that was STARTING at a restart may have been submitted: it is not started a second time. */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedStarts() {
        for (var job : this.repository.findByState(GatedResourceJobState.STARTING)) {
            this.gate.finish(job, GatedResourceJobState.FAILED, "Start interrupted by a restart of the resource "
                    + "management; check the resource before requesting the job again");
        }
    }

    @Scheduled(fixedDelayString = "${resource-management.production-windows.tick-ms:10000}",
            initialDelayString = "${resource-management.production-windows.tick-ms:10000}")
    public void tick() {
        this.dropUnapproved();
        this.repository.findByFinishedAtIsNotNullAndPayloadRefIsNotNull().forEach(this.gate::deletePayload);
        for (var job : this.repository.findByState(GatedResourceJobState.WAITING)) {
            try {
                this.process(job);
            } catch (Exception e) {
                // Class name only: messages of client exceptions may contain tokens
                LOG.warn("Processing gated job [id='{}'] failed ({})", job.getId(), e.getClass().getSimpleName());
            }
        }
    }

    private void dropUnapproved() {
        var now = this.clock.instant();
        for (var job : this.repository.findByState(GatedResourceJobState.AWAITING_APPROVAL)) {
            if (now.isBefore(job.getDeadline().toInstant())) {
                continue;
            }
            try {
                this.gate.finish(job, GatedResourceJobState.TIMED_OUT, "Not approved before "
                        + job.getDeadline().toInstant());
            } catch (OptimisticLockingFailureException e) {
                LOG.info("Gated job [id='{}'] changed meanwhile, not dropped", job.getId());
            }
        }
    }

    void process(GatedResourceJob job) {
        var now = this.clock.instant();
        if (!now.isBefore(job.getDeadline().toInstant())) {
            this.gate.finish(job, GatedResourceJobState.TIMED_OUT, "Production window did not open before "
                    + job.getDeadline().toInstant() + " (last: " + job.getLastEvaluation() + ")");
            return;
        }
        var last = job.getLastEvaluatedAt();
        var next = job.getNextWindowStart();
        var due = last == null || !now.isBefore(last.toInstant().plusSeconds(job.getPollIntervalSeconds()))
                || (next != null && !now.isBefore(next.toInstant()) && last.before(next));
        if (!due) {
            return;
        }
        var emergency = false;
        if (job.getChangeRequestId() != null) {
            var approval = this.approvalOf(job);
            if (approval.isEmpty()) {
                return;
            }
            emergency = approval.get() == ResourceChangeApprovals.Approval.EXECUTING_EMERGENCY;
        }
        var states = new ArrayList<ProductionWindowState>();
        for (var window : job.getWindows().entrySet()) {
            try {
                states.add(this.productionWindows.stateOf(window.getKey(), window.getValue()));
            } catch (ResponseStatusException e) {
                if (e.getStatusCode() != HttpStatus.GONE) {
                    throw e;
                }
                this.gate.finish(job, GatedResourceJobState.FAILED, e.getReason());
                return;
            }
        }
        ResourceJobGate.evaluated(job, states, now);
        if (!emergency && !states.stream().allMatch(ProductionWindowState::open)) {
            this.repository.save(job);
            return;
        }
        // with a change request its approval was confirmed above
        var approved = job.getChangeRequestId() != null;
        try {
            if (approved) {
                this.requesterRights.checkApproved(job.getRequestedBy(), job.getAccessChecked());
            } else {
                this.requesterRights.check(job.getRequestedBy(), job.getAccessChecked());
            }
        } catch (RequesterRights.RequesterRightsLostException e) {
            this.gate.finish(job, GatedResourceJobState.FAILED, e.getMessage());
            return;
        } catch (RuntimeException e) {
            LOG.warn("Gated job [id='{}'] keeps waiting, rights of the requester unknown ({})", job.getId(),
                    e.getClass().getSimpleName());
            job.setLastEvaluation("Window open, but the rights of the requester could not be checked in Keycloak");
            this.repository.save(job);
            return;
        }
        if (!approved && !this.changeControlPermits(job)) {
            return;
        }
        this.start(job);
    }

    /**
     * The approval of the job's change request, asked at every evaluation: it may be revoked while the job waits.
     *
     * @return empty if the job must not go on now; the reason is stored
     */
    private Optional<ResourceChangeApprovals.Approval> approvalOf(GatedResourceJob job) {
        final ResourceChangeApprovals.Approval approval;
        try {
            approval = this.approvals.approvalOf(job.getChangeRequestId(), ResourceJobGate.targetRefOf(job),
                    job.getContentHash());
        } catch (RuntimeException e) {
            LOG.warn("Gated job [id='{}'] keeps waiting, approval of change request [id='{}'] unknown ({})",
                    job.getId(), job.getChangeRequestId(), e.getClass().getSimpleName());
            job.setLastEvaluation("The approval of the change request could not be checked");
            this.repository.save(job);
            return Optional.empty();
        }
        if (approval == ResourceChangeApprovals.Approval.NONE) {
            this.gate.finish(job, GatedResourceJobState.FAILED, "Change request '" + job.getChangeRequestId()
                    + "' does not permit the job (any more)");
            return Optional.empty();
        }
        return Optional.of(approval);
    }

    /** The resource may have come under change control while the job waited. */
    private boolean changeControlPermits(GatedResourceJob job) {
        for (var resourceId : job.getResourceIds()) {
            final boolean underChangeControl;
            try {
                underChangeControl = this.changeControlClient.isUnderChangeControl(resourceId);
            } catch (RuntimeException e) {
                LOG.warn("Gated job [id='{}'] keeps waiting, change control of resource [id='{}'] unknown ({})",
                        job.getId(), resourceId, e.getClass().getSimpleName());
                job.setLastEvaluation("Window open, but the change control setting could not be checked");
                this.repository.save(job);
                return false;
            }
            if (underChangeControl) {
                this.gate.finish(job, GatedResourceJobState.FAILED, "Resource '" + resourceId
                        + "' came under change control while the job waited");
                return false;
            }
        }
        return true;
    }

    private void start(GatedResourceJob waitingJob) {
        final DelayedJobToken token;
        try {
            token = DelayedJobToken.of(this.serviceAccount.call(), waitingJob.getRequestedBy());
        } catch (Exception e) {
            LOG.warn("Gated job [id='{}'] keeps waiting, no service account token ({})", waitingJob.getId(),
                    e.getClass().getSimpleName());
            waitingJob.setLastEvaluation("Window open, but the resource management could not log in to Keycloak");
            this.repository.save(waitingJob);
            return;
        }
        final Optional<String> payload;
        try {
            payload = this.gate.readPayload(waitingJob);
        } catch (RuntimeException e) {
            LOG.warn("Gated job [id='{}'] keeps waiting, its parameters could not be read from Vault ({})",
                    waitingJob.getId(), e.getClass().getSimpleName());
            waitingJob.setLastEvaluation("Window open, but the parameters of the job could not be read from Vault");
            this.repository.save(waitingJob);
            return;
        }
        // Claim the job: fails if it was cancelled meanwhile (version of the entity)
        final GatedResourceJob job;
        try {
            waitingJob.setState(GatedResourceJobState.STARTING);
            job = this.repository.saveAndFlush(waitingJob);
        } catch (OptimisticLockingFailureException e) {
            LOG.info("Gated job [id='{}'] changed meanwhile, not started", waitingJob.getId());
            return;
        }
        // after the claim: a job that was cancelled meanwhile has no payload either
        if (payload.isEmpty()) {
            this.gate.finish(job, GatedResourceJobState.FAILED, "The parameters of the job no longer exist");
            return;
        }
        job.setPayload(payload.get());
        try {
            var handler = this.handlers.get(job.getKind());
            if (handler == null) {
                throw new IllegalStateException("No handler for " + job.getKind());
            }
            job.setReference(handler.start(job, token));
        } catch (ResponseStatusException e) {
            this.gate.finish(job, GatedResourceJobState.FAILED, "Starting the job failed: " + e.getReason());
            return;
        } catch (Exception e) {
            LOG.warn("Starting gated job [id='{}'] failed ({})", job.getId(), e.getClass().getSimpleName());
            this.gate.finish(job, GatedResourceJobState.FAILED,
                    "Starting the job failed (" + e.getClass().getSimpleName() + ")");
            return;
        }
        this.gate.finish(job, GatedResourceJobState.STARTED, null);
    }
}
