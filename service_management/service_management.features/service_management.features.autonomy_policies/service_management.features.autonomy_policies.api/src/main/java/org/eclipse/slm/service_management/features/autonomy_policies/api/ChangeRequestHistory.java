package org.eclipse.slm.service_management.features.autonomy_policies.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Port to the change requests, implemented by the change request feature. The autonomy policies need it for the rate
 * limit, the no-stacking rule and the review deadline.
 */
public interface ChangeRequestHistory {

    /**
     * Number of change requests on one of the given targets that were approved automatically by the given policy
     * since the given time.
     */
    long countAutoApprovedSince(UUID policyId, Collection<UUID> targetIds, Instant since);

    /** Whether a change request on one of the given targets was approved automatically and is not reviewed yet. */
    boolean hasUnreviewedAutoApproval(Collection<UUID> targetIds);

    /**
     * Number of approvals the risk class needs, empty if it is unknown here (e.g. without change requests). A policy
     * replaces only a single approval.
     */
    default java.util.OptionalInt requiredApprovals(int riskClass) {
        return java.util.OptionalInt.empty();
    }

    /** Automatically approved change requests whose review deadline has passed and that are still not reviewed. */
    List<OverdueReview> findOverdueReviews(Instant now);

    record OverdueReview(UUID changeRequestId, String approverRef, Instant reviewDueAt) {
    }
}
