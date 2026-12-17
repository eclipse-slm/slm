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

    /**
     * The change requests whose target resource or service instance is {@code targetId}, and those without a single
     * target (e.g. rollouts) that affect it, newest first.
     */
    List<ChangeRequest> findByTarget(UUID targetId, Set<ChangeRequestState> states, Instant createdSince);

    /** Number of change requests of the target with an approval of {@code approverType} since {@code since}. */
    long countByTargetAndApproverTypeSince(UUID targetId, ApproverType approverType, Instant since);

    /** The change request that started the ansible job, if any. */
    Optional<ChangeRequest> findByJobId(String jobId);

    /** The risk class of the given level, empty if there is none. */
    Optional<org.eclipse.slm.service_management.features.change_requests.api.RiskClass> findRiskClass(int level);

    /** Automatically approved change requests whose review is still pending and due before the given time. */
    List<ChangeRequest> findPendingReviewsDueBefore(Instant dueBefore);
}
