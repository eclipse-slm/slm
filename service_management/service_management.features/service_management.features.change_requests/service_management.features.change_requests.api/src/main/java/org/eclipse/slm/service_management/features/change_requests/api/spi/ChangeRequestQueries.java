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

    /**
     * The change requests of any of the given targets (as {@link #findByTarget}: target resource or service instance,
     * or affected by a change request without a single target), each once, newest first, in all states. Only those
     * created, submitted or decided at or after {@code activeSince} (null: all): an automatic approval is decided when
     * the change request is submitted, so a lower bound of a time window finds every automatic approval within it,
     * also of a change request created earlier.
     */
    default List<ChangeRequest> findByTargets(java.util.Collection<UUID> targetIds, Instant activeSince) {
        var byId = new java.util.LinkedHashMap<UUID, ChangeRequest>();
        for (var targetId : targetIds) {
            for (var cr : findByTarget(targetId, Set.of(), null)) {
                if (activeSince == null || isActiveSince(cr, activeSince)) {
                    byId.putIfAbsent(cr.id(), cr);
                }
            }
        }
        return byId.values().stream()
                .sorted(java.util.Comparator.comparing(ChangeRequest::createdAt,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .toList();
    }

    private static boolean isActiveSince(ChangeRequest cr, Instant since) {
        return java.util.stream.Stream.of(cr.createdAt(), cr.submittedAt(), cr.decidedAt())
                .anyMatch(t -> t != null && !t.isBefore(since));
    }

    /** Number of change requests of the target with an approval of {@code approverType} since {@code since}. */
    long countByTargetAndApproverTypeSince(UUID targetId, ApproverType approverType, Instant since);

    /** The change request that started the ansible job, if any. */
    Optional<ChangeRequest> findByJobId(String jobId);

    /** The risk class of the given level, empty if there is none. */
    Optional<org.eclipse.slm.service_management.features.change_requests.api.RiskClass> findRiskClass(int level);

    /** Automatically approved change requests whose review is still pending and due before the given time. */
    List<ChangeRequest> findPendingReviewsDueBefore(Instant dueBefore);
}
