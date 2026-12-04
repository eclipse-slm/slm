package org.eclipse.slm.ansible_service.service.app.persistence;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AnsibleJobRepository extends JpaRepository<AnsibleJobEntity, UUID> {

    /** Jobs of one owner, identified by issuer and subject. */
    List<AnsibleJobEntity> findByOwnerIssuerAndOwnerOrderByCreatedAtDesc(String ownerIssuer, String owner);

    /** All jobs of one issuer (tenant), e.g. for admins of that issuer. */
    List<AnsibleJobEntity> findByOwnerIssuerOrderByCreatedAtDesc(String ownerIssuer);

    List<AnsibleJobEntity> findByStatusIn(Collection<AnsibleJobStatus> statuses);

    /** Number of jobs of one issuer per status (statuses without jobs are missing). */
    @Query("select new org.eclipse.slm.ansible_service.service.app.persistence.StatusCount(j.status, count(j)) "
            + "from AnsibleJobEntity j where j.ownerIssuer = :issuer group by j.status")
    List<StatusCount> countByStatus(@Param("issuer") String issuer);

    long countByOwnerIssuerAndStatusAndFinishedAtGreaterThanEqual(String ownerIssuer, AnsibleJobStatus status,
                                                                  Instant finishedSince);

    /** Images used by jobs of one issuer created at or after {@code since}, with last use and number of jobs. */
    @Query("select new org.eclipse.slm.ansible_service.service.app.persistence.ImageUsage(j.image, max(j.createdAt), count(j)) "
            + "from AnsibleJobEntity j where j.ownerIssuer = :issuer and j.createdAt >= :since group by j.image")
    List<ImageUsage> findImageUsage(@Param("issuer") String issuer, @Param("since") Instant since);

    /**
     * Ids of jobs whose log is due for removal by the log retention: in one of {@code statuses} (the final ones),
     * finished before {@code finishedBefore}, log not removed yet and with log content left (log chunks or event
     * output). Jobs that never had a log are not returned, so they are never marked as cleaned up.
     */
    @Query("select j.id from AnsibleJobEntity j where j.status in :statuses and j.finishedAt < :finishedBefore "
            + "and j.logsPurgedAt is null "
            + "and (exists (select c.id from JobLogChunkEntity c where c.jobId = j.id) "
            + "or exists (select e.id from JobEventEntity e where e.jobId = j.id and e.stdout is not null)) "
            + "order by j.finishedAt asc")
    List<UUID> findJobIdsWithExpiredLogs(@Param("statuses") Collection<AnsibleJobStatus> statuses,
                                         @Param("finishedBefore") Instant finishedBefore, Pageable page);

    /** Marks the log of the jobs {@code ids} as removed by the log retention (one bulk statement). */
    @Transactional
    @Modifying
    @Query("update AnsibleJobEntity j set j.logsPurgedAt = :purgedAt, j.logRetentionDays = :retentionDays "
            + "where j.id in :ids")
    int markLogsPurged(@Param("ids") Collection<UUID> ids, @Param("purgedAt") Instant purgedAt,
                       @Param("retentionDays") Long retentionDays);
}
