package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Read access for other features (no access check: callers are internal). */
public interface ChangeRequestQueries {

    Optional<ChangeRequest> findById(UUID changeRequestId);

    /** The change requests whose target resource or service instance is {@code targetId}. */
    List<ChangeRequest> findByTarget(UUID targetId, Set<ChangeRequestState> states, Instant createdSince);

    /** Number of change requests of the target with an approval of {@code approverType} since {@code since}. */
    long countByTargetAndApproverTypeSince(UUID targetId, ApproverType approverType, Instant since);

    /**
     * Change requests decided (approved or rejected) since {@code since}, whatever their target. Bounded by the time
     * window, not by the number of change requests of a target.
     */
    List<ChangeRequest> findDecidedSince(Instant since);

    /** The change requests of the target ({@code targetId} as resource or instance, for a rollout
     * also as affected one) whose review is still pending.
     */
    List<ChangeRequest> findPendingReviewsByTarget(UUID targetId);

    /** The change request that started the ansible job, if any. */
    Optional<ChangeRequest> findByJobId(String jobId);

    /** The risk class of the given level, empty if there is none. */
    Optional<org.eclipse.slm.service_management.features.change_requests.api.RiskClass> findRiskClass(int level);

    /** Automatically approved change requests whose review is still pending and due before the given time. */
    List<ChangeRequest> findPendingReviewsDueBefore(Instant dueBefore);
}
