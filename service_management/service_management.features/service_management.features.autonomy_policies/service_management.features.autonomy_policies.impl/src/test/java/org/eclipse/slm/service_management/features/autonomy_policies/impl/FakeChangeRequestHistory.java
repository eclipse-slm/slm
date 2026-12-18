package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeRequestHistory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

class FakeChangeRequestHistory implements ChangeRequestHistory {

    long autoApproved;
    boolean unreviewed;
    final List<OverdueReview> overdue = new ArrayList<>();
    final java.util.Map<Integer, Integer> requiredApprovals = new java.util.HashMap<>();
    /** Target ids the rate limit and the stacking rule were asked for, in call order. */
    final List<Collection<UUID>> askedTargetIds = new ArrayList<>();

    /** Target ids the rate limit was asked for. */
    final List<Collection<UUID>> askedRateLimitTargetIds = new ArrayList<>();

    @Override
    public java.util.OptionalInt requiredApprovals(int riskClass) {
        var required = requiredApprovals.get(riskClass);
        return required == null ? java.util.OptionalInt.empty() : java.util.OptionalInt.of(required);
    }

    @Override
    public long countAutoApprovedSince(Collection<UUID> targetIds, Instant since) {
        askedRateLimitTargetIds.add(List.copyOf(targetIds));
        return autoApproved;
    }

    @Override
    public boolean hasUnreviewedAutoApproval(Collection<UUID> targetIds) {
        askedTargetIds.add(List.copyOf(targetIds));
        return unreviewed;
    }

    @Override
    public List<OverdueReview> findOverdueReviews(Instant now) {
        return overdue;
    }
}
