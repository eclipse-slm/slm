package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface ChangeRequestJpaRepository extends JpaRepository<ChangeRequestEntity, UUID> {

    @Query("select c from ChangeRequestEntity c where (c.targetResourceId = :targetId or c.targetServiceInstanceId = :targetId)"
            + " and c.state in :states and c.createdAt >= :since order by c.createdAt desc")
    List<ChangeRequestEntity> findByTarget(@Param("targetId") UUID targetId,
                                           @Param("states") Collection<ChangeRequestState> states,
                                           @Param("since") Instant since);

    /** Change requests whose target resource or service instance is one of the ids, active since the given time. */
    @Query("select c from ChangeRequestEntity c where (c.targetResourceId in :ids or c.targetServiceInstanceId in :ids)"
            + " and (c.createdAt >= :since or c.submittedAt >= :since or c.decidedAt >= :since)"
            + " order by c.createdAt desc")
    List<ChangeRequestEntity> findByTargets(@Param("ids") Collection<UUID> ids, @Param("since") Instant since);

    /**
     * Change requests without a single target (e.g. rollouts), active since the given time; their affected targets
     * are stored as text, so the caller filters them.
     */
    @Query("select c from ChangeRequestEntity c where c.targetResourceId is null and c.targetServiceInstanceId is null"
            + " and (c.createdAt >= :since or c.submittedAt >= :since or c.decidedAt >= :since)"
            + " order by c.createdAt desc")
    List<ChangeRequestEntity> findWithoutSingleTarget(@Param("since") Instant since);

    @Query("select c from ChangeRequestEntity c join c.jobIds j where j = :jobId")
    Optional<ChangeRequestEntity> findByJobId(@Param("jobId") String jobId);

    List<ChangeRequestEntity> findByStateAndTargetServiceInstanceId(ChangeRequestState state, UUID targetServiceInstanceId);

    List<ChangeRequestEntity> findAllByOrderByCreatedAtDesc();

    boolean existsByToVersionIdAndStateIn(UUID toVersionId, Collection<ChangeRequestState> states);

    @Query("select c from ChangeRequestEntity c where c.reviewStatus = :status and c.reviewDueAt < :dueBefore")
    List<ChangeRequestEntity> findByReviewStatusAndReviewDueAtBefore(@Param("status") ReviewStatus status,
                                                                     @Param("dueBefore") Instant dueBefore);

    /** Rollbacks and rollouts of agents created since the given time (approval-free ones are filtered by the caller). */
    @Query("select c from ChangeRequestEntity c where c.requesterType = org.eclipse.slm.service_management.features."
            + "change_requests.api.RequesterType.AGENT and c.createdAt >= :since and c.action in ("
            + "org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.ROLLBACK, "
            + "org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.ROLLOUT)")
    List<ChangeRequestEntity> findApprovalFreeAgentRollbacksSince(@Param("since") Instant since);
}
