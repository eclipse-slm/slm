package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.GatedServiceJobJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTarget;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

/**
 * The production windows (job gates) as the rollouts see them: the job a target waits in, the waiting job of a
 * target whose link was lost, and cancelling the waiting jobs of a rollout that ends.
 */
@Component
public class ServiceRolloutGates {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceRolloutGates.class);

    private final GatedServiceJobJpaRepository gatedServiceJobJpaRepository;

    private final JobGateService jobGateService;

    public ServiceRolloutGates(GatedServiceJobJpaRepository gatedServiceJobJpaRepository,
                               JobGateService jobGateService) {
        this.gatedServiceJobJpaRepository = gatedServiceJobJpaRepository;
        this.jobGateService = jobGateService;
    }

    public Optional<GatedServiceJob> find(UUID gatedJobId) {
        return gatedJobId == null ? Optional.empty() : this.gatedServiceJobJpaRepository.findById(gatedJobId);
    }

    /** The newest job of the instance that waits for its window on behalf of the change request, if any. */
    public Optional<GatedServiceJob> waitingJobOf(UUID serviceInstanceId, UUID changeRequestId) {
        if (serviceInstanceId == null || changeRequestId == null) {
            return Optional.empty();
        }
        return this.gatedServiceJobJpaRepository.findByServiceInstanceIdAndState(serviceInstanceId,
                        GatedJobState.WAITING).stream()
                .filter(job -> changeRequestId.equals(job.getChangeRequestId()))
                .max(Comparator.comparing(GatedServiceJob::getCreated));
    }

    /** Who cancels the waiting jobs of a rollout (stored as {@code cancelledBy} of the gated job). */
    public static String cancelledBy(ServiceRollout rollout) {
        return "rollout " + rollout.getId();
    }

    /** Whether the job was cancelled by the rollout itself (cancel, pause), so its end is no failure of the target. */
    public static boolean isCancelledBy(GatedServiceJob job, ServiceRollout rollout) {
        return job.getState() == GatedJobState.CANCELLED && cancelledBy(rollout).equals(job.getCancelledBy());
    }

    /**
     * Cancels the waiting job of a target of {@code rollout}.
     *
     * @return true if it was cancelled or no longer exists; false if it does not wait any more (409: being started,
     * started or ended otherwise), then the target is followed until its job ends
     * @throws RuntimeException any other error (left to the error handling of the caller)
     */
    public boolean cancel(UUID gatedJobId, ServiceRollout rollout) {
        if (gatedJobId == null) {
            return true;
        }
        try {
            if (this.jobGateService.cancel(gatedJobId, cancelledBy(rollout)).isEmpty()) {
                LOG.info("Gated job [id='{}'] of rollout [id='{}'] no longer exists", gatedJobId, rollout.getId());
            }
            return true;
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().value() != HttpStatus.CONFLICT.value()) {
                throw e;
            }
            LOG.info("Gated job [id='{}'] of rollout [id='{}'] not cancelled ({}), following it", gatedJobId,
                    rollout.getId(), e.getReason());
            return false;
        }
    }

    /**
     * A paused rollout does not hold slots of production windows: its waiting jobs are cancelled and their targets are
     * pending again, so a resume starts them on the normal path (with a fresh check of the change request). Jobs that
     * are already being started are followed.
     *
     * @param logErrors true: errors other than 409 are only logged per target (the target stays waiting and the
     *                  executor tries again on its next tick); false: they are thrown
     */
    public void releaseWaitingTargets(ServiceRollout rollout, boolean logErrors) {
        for (var target : rollout.getTargets()) {
            if (target.getState() == ServiceRolloutTargetState.WAITING
                    && this.cancel(target, rollout, logErrors)) {
                LOG.info("Rollout [id='{}'] paused: waiting job of service instance [id='{}'] cancelled, target is "
                        + "pending again", rollout.getId(), target.getServiceInstanceId());
                backToPending(target);
            }
        }
    }

    /** A target that was not started (its waiting job was cancelled by the rollout) is pending again. */
    static void backToPending(ServiceRolloutTarget target) {
        target.setState(ServiceRolloutTargetState.PENDING);
        target.setGatedJobId(null);
        target.setStartedAt(null);
        target.setLastSeenRunningAt(null);
        target.setMessage(null);
    }

    private boolean cancel(ServiceRolloutTarget target, ServiceRollout rollout, boolean logErrors) {
        try {
            return this.cancel(target.getGatedJobId(), rollout);
        } catch (RuntimeException e) {
            if (!logErrors) {
                throw e;
            }
            LOG.warn("Rollout [id='{}']: waiting job [id='{}'] not cancelled, retried by the executor: {}",
                    rollout.getId(), target.getGatedJobId(), e.getMessage());
            return false;
        }
    }

    /**
     * Cancels the waiting jobs of the targets of an ending rollout; their targets are skipped with {@code message}.
     * Targets whose job could not be cancelled stay waiting: the executor follows them (being started) or tries the
     * cancel again on its next tick (other errors, which are only logged here so that the end of the rollout, e.g. on
     * the failure of its change request, is not held up).
     */
    public void cancelWaitingTargets(ServiceRollout rollout, String message, Date now) {
        for (var target : rollout.getTargets()) {
            if (target.getState() == ServiceRolloutTargetState.WAITING && this.cancel(target, rollout, true)) {
                target.setState(ServiceRolloutTargetState.SKIPPED);
                target.setMessage(message);
                target.setFinishedAt(now);
            }
        }
    }
}
