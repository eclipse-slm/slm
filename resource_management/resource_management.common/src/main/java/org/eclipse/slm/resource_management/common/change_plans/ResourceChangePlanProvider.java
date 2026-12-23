package org.eclipse.slm.resource_management.common.change_plans;

import java.util.Optional;
import java.util.UUID;

/**
 * Plans of one type that wait for the approval of a change request, e.g. single jobs. Called by the service management,
 * which owns the change requests. All methods may be repeated.
 */
public interface ResourceChangePlanProvider {

    /** Unique, part of the target of the change requests; without colon. */
    String type();

    /** @return empty if the plan does not exist */
    Optional<ResourceChangePlan> plan(String id);

    /**
     * The change request was approved and is being executed. Called right after the approval: the plan waits for its
     * scheduled time and production windows itself. The approval has to be confirmed with
     * {@link org.eclipse.slm.resource_management.common.jobguard.ResourceChangeApprovals} before every start of a job.
     */
    void start(String id, UUID changeRequestId);

    /** The change request was rejected, withdrawn or failed: start nothing any more, running jobs finish. */
    void end(String id, UUID changeRequestId, ResourceChangePlanOutcome outcome, String reason);

    ResourceChangePlanStatus status(String id);
}
