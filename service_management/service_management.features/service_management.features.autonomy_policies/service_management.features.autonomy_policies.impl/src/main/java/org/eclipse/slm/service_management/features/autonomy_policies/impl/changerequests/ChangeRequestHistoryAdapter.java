package org.eclipse.slm.service_management.features.autonomy_policies.impl.changerequests;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicy;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus;
import org.eclipse.slm.service_management.features.autonomy_policies.api.ChangeRequestHistory;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.PolicyJson;
import org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence.AutonomyPolicyVersionJpaRepository;
import org.eclipse.slm.service_management.features.change_requests.api.Approval;
import org.eclipse.slm.service_management.features.change_requests.api.ApprovalDecision;
import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestQueries;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * {@link ChangeRequestHistory} on top of the change requests feature. The queries are looked up lazily because the
 * change request service itself calls the autonomy policy evaluator.
 */
@Component
public class ChangeRequestHistoryAdapter implements ChangeRequestHistory {

    private final ObjectProvider<ChangeRequestQueries> queries;
    private final AutonomyPolicyVersionJpaRepository versions;

    public ChangeRequestHistoryAdapter(ObjectProvider<ChangeRequestQueries> queries,
                                       AutonomyPolicyVersionJpaRepository versions) {
        this.queries = queries;
        this.versions = versions;
    }

    @Override
    public long countAutoApprovedSince(Collection<UUID> targetIds, Instant since) {
        var crQueries = queries.getIfAvailable();
        if (crQueries == null || targetIds.isEmpty()) {
            return 0;
        }
        // Counted by the time of the approval, not of the creation: a change request created earlier and submitted
        // later counts as well. Only the change requests decided within the window are loaded, not the whole history
        // of the targets.
        var approved = crQueries.findDecidedSince(since).stream()
                .filter(cr -> policyApproval(cr)
                        .filter(a -> AutonomyPolicy.policyIdOfApproverRef(a.approverRef()) != null)
                        .filter(a -> a.decidedAt() != null && !a.decidedAt().isBefore(since))
                        .isPresent())
                .toList();
        long max = 0;
        for (var targetId : targetIds) {
            max = Math.max(max, approved.stream().filter(cr -> touches(cr, targetId)).count());
        }
        return max;
    }

    private static boolean touches(ChangeRequest cr, UUID id) {
        return id.equals(cr.targetResourceId()) || id.equals(cr.targetServiceInstanceId())
                || (cr.affectedResourceIds() != null && cr.affectedResourceIds().contains(id))
                || (cr.affectedServiceInstanceIds() != null && cr.affectedServiceInstanceIds().contains(id));
    }

    @Override
    public java.util.OptionalInt requiredApprovals(int riskClass) {
        var crQueries = queries.getIfAvailable();
        if (crQueries == null) {
            return java.util.OptionalInt.empty();
        }
        return crQueries.findRiskClass(riskClass).map(rc -> java.util.OptionalInt.of(rc.requiredApprovals()))
                .orElseGet(java.util.OptionalInt::empty);
    }

    @Override
    public boolean hasUnreviewedAutoApproval(Collection<UUID> targetIds) {
        var crQueries = queries.getIfAvailable();
        if (crQueries == null) {
            return false;
        }
        // only the open reviews, not the whole history of the targets
        return targetIds.stream().anyMatch(id -> crQueries.findPendingReviewsByTarget(id).stream()
                .anyMatch(cr -> cr.reviewStatus() == ReviewStatus.PENDING));
    }

    @Override
    public List<OverdueReview> findOverdueReviews(Instant now) {
        var crQueries = queries.getIfAvailable();
        if (crQueries == null) {
            return List.of();
        }
        // Only automatic approvals by a policy; e.g. emergency changes reviewed by an admin are not ours
        return crQueries.findPendingReviewsDueBefore(now).stream()
                .flatMap(cr -> policyApproval(cr)
                        .filter(a -> AutonomyPolicy.policyIdOfApproverRef(a.approverRef()) != null)
                        .map(a -> new OverdueReview(cr.id(), a.approverRef(), cr.reviewDueAt()))
                        .stream())
                .toList();
    }

    private static Optional<Approval> policyApproval(ChangeRequest cr) {
        return cr.approvals() == null ? Optional.empty() : cr.approvals().stream()
                .filter(a -> a.approverType() == ApproverType.POLICY && a.decision() == ApprovalDecision.APPROVED)
                .findFirst();
    }
}
