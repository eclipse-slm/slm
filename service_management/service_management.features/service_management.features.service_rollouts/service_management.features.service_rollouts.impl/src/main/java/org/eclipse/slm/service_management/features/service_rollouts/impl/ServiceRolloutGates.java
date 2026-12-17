package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.GatedServiceJobJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.gates.JobGateService;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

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

    /**
     * Cancels the waiting job of a target; true if it was cancelled (or no longer exists), false if it does not wait
     * any more (starting, started or ended otherwise): then the target is followed until its job ends.
     */
    public boolean cancel(UUID gatedJobId, String cancelledBy) {
        if (gatedJobId == null) {
            return true;
        }
        try {
            this.jobGateService.cancel(gatedJobId, cancelledBy);
            return true;
        } catch (RuntimeException e) {
            LOG.info("Gated job [id='{}'] not cancelled ({}), following it", gatedJobId, e.getMessage());
            return false;
        }
    }

    /**
     * Cancels the waiting jobs of the targets of an ending rollout; their targets are skipped with {@code message}.
     * Targets whose job could not be cancelled (starting) stay waiting.
     */
    public void cancelWaitingTargets(ServiceRollout rollout, String message, Date now) {
        for (var target : rollout.getTargets()) {
            if (target.getState() == ServiceRolloutTargetState.WAITING
                    && this.cancel(target.getGatedJobId(), "rollout " + rollout.getId())) {
                target.setState(ServiceRolloutTargetState.SKIPPED);
                target.setMessage(message);
                target.setFinishedAt(now);
            }
        }
    }
}
