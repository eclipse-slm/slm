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
    public long countAutoApprovedSince(UUID policyId, Collection<UUID> targetIds, Instant since) {
        var prefix = "policy:" + policyId + "@";
        // Counted by the time of the approval, not of the creation: a change request created earlier and submitted
        // later counts as well
        return changeRequestsOf(targetIds, null)
                .filter(cr -> policyApproval(cr)
                        .filter(a -> a.approverRef() != null && a.approverRef().startsWith(prefix))
                        .filter(a -> a.decidedAt() != null && !a.decidedAt().isBefore(since))
                        .isPresent())
                .count();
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
        return changeRequestsOf(targetIds, null).anyMatch(cr -> cr.reviewStatus() == ReviewStatus.PENDING);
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

    /** The change requests of the given targets, each once. */
    private Stream<ChangeRequest> changeRequestsOf(Collection<UUID> targetIds, Instant createdSince) {
        var crQueries = queries.getIfAvailable();
        if (crQueries == null) {
            return Stream.empty();
        }
        Map<UUID, ChangeRequest> byId = new LinkedHashMap<>();
        for (var targetId : targetIds) {
            for (var cr : crQueries.findByTarget(targetId, Set.of(), createdSince)) {
                byId.putIfAbsent(cr.id(), cr);
            }
        }
        return byId.values().stream();
    }

    private static Optional<Approval> policyApproval(ChangeRequest cr) {
        return cr.approvals() == null ? Optional.empty() : cr.approvals().stream()
                .filter(a -> a.approverType() == ApproverType.POLICY && a.decision() == ApprovalDecision.APPROVED)
                .findFirst();
    }
}
