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

    @Query("select c from ChangeRequestEntity c where c.decidedAt >= :since order by c.decidedAt desc")
    List<ChangeRequestEntity> findDecidedSince(@Param("since") Instant since);

    @Query("select c from ChangeRequestEntity c where (c.targetResourceId = :targetId or c.targetServiceInstanceId = :targetId)"
            + " and c.reviewStatus = :status")
    List<ChangeRequestEntity> findByTargetAndReviewStatus(@Param("targetId") UUID targetId,
                                                         @Param("status") ReviewStatus status);

    /** Change requests without a single target (rollouts); their affected targets are filtered by the caller. */
    @Query("select c from ChangeRequestEntity c where c.targetResourceId is null and c.targetServiceInstanceId is null"
            + " and c.reviewStatus = :status")
    List<ChangeRequestEntity> findWithoutSingleTargetByReviewStatus(@Param("status") ReviewStatus status);

    @Query("select c from ChangeRequestEntity c join c.jobIds j where j = :jobId")
    Optional<ChangeRequestEntity> findByJobId(@Param("jobId") String jobId);

    List<ChangeRequestEntity> findByStateAndTargetServiceInstanceId(ChangeRequestState state, UUID targetServiceInstanceId);

    List<ChangeRequestEntity> findAllByOrderByCreatedAtDesc();

    List<ChangeRequestEntity> findByTargetRefAndStateIn(String targetRef, Collection<ChangeRequestState> states);

    List<ChangeRequestEntity> findByState(ChangeRequestState state);

    List<ChangeRequestEntity> findByStateInOrderByCreatedAtDesc(Collection<ChangeRequestState> states);

    List<ChangeRequestEntity> findByStateInAndArchivedFalseOrderByCreatedAtDesc(Collection<ChangeRequestState> states);

    boolean existsByRiskClassAndStateIn(int riskClass, Collection<ChangeRequestState> states);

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
