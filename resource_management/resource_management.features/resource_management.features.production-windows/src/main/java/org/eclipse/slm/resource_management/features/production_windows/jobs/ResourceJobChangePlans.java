package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanOutcome;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlan;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanProvider;
import org.eclipse.slm.resource_management.common.change_plans.ResourceChangePlanStatus;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Single jobs (capability, cluster, firmware) that were stored by {@link ResourceJobGate#awaitApproval}. */
@Component
public class ResourceJobChangePlans implements ResourceChangePlanProvider {

    private final GatedResourceJobJpaRepository repository;
    private final ResourceJobGate gate;
    private final List<GatedResourceJobHandler> handlers;

    public ResourceJobChangePlans(GatedResourceJobJpaRepository repository, ResourceJobGate gate,
                                  List<GatedResourceJobHandler> handlers) {
        this.repository = repository;
        this.gate = gate;
        this.handlers = handlers;
    }

    @Override
    public String type() {
        return ResourceJobGate.PLAN_TYPE;
    }

    @Override
    public Optional<ResourceChangePlan> plan(String id) {
        return this.find(id).map(job -> new ResourceChangePlan(this.type(), id,
                job.getKind() + (job.getSubject() == null ? "" : ": " + job.getSubject()), job.getRequestedBy(),
                job.getKind(), job.getResourceIds().stream().map(resourceId -> new ResourceChangePlan.Item(resourceId,
                        job.getSubject(), job.getSubjectId(), job.getFromVersion(), job.getToVersion())).toList(),
                null, job.getContentHash()));
    }

    @Override
    public void start(String id, UUID changeRequestId) {
        this.gate.approved(this.load(id), changeRequestId);
    }

    @Override
    public void end(String id, UUID changeRequestId, ResourceChangePlanOutcome outcome, String reason) {
        this.find(id).ifPresent(job -> this.gate.disapproved(job, changeRequestId, reason));
    }

    @Override
    public ResourceChangePlanStatus status(String id) {
        var job = this.load(id);
        return switch (job.getState()) {
            case AWAITING_APPROVAL, WAITING, STARTING -> ResourceChangePlanStatus.running(job.getLastEvaluation());
            case TIMED_OUT, FAILED -> ResourceChangePlanStatus.failed(job.getFailure());
            case CANCELLED -> ResourceChangePlanStatus.canceled(job.getFailure());
            case STARTED -> this.handlers.stream().filter(handler -> handler.kinds().contains(job.getKind()))
                    .findFirst().orElseThrow(() -> new IllegalStateException("No handler for " + job.getKind()))
                    .result(job);
        };
    }

    private GatedResourceJob load(String id) {
        return this.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Gated job '" + id + "' not found"));
    }

    private Optional<GatedResourceJob> find(String id) {
        final UUID jobId;
        try {
            jobId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        // a job without hash was not stored to be approved
        return this.repository.findById(jobId).filter(job -> job.getContentHash() != null);
    }
}
