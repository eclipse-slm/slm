package org.eclipse.slm.ansible_service.service.app.persistence;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface JobEventRepository extends JpaRepository<JobEventEntity, Long> {

    List<JobEventEntity> findByJobIdOrderByCounterAsc(UUID jobId);

    @Query("select coalesce(max(e.counter), 0) from JobEventEntity e where e.jobId = :jobId")
    int findMaxCounter(@Param("jobId") UUID jobId);

    /** Ids of up to {@code page.getPageSize()} events of the jobs {@code jobIds} that still carry output. */
    @Query("select e.id from JobEventEntity e where e.jobId in :jobIds and e.stdout is not null order by e.id asc")
    List<Long> findIdsWithStdoutByJobIdIn(@Param("jobIds") Collection<UUID> jobIds, Pageable page);

    /**
     * Removes the output ({@code stdout}, part of the job log) of the events {@code ids} with one bulk statement; the
     * events themselves (counter, type, host, task, failed flag, time) are kept for the job history.
     */
    @Transactional
    @Modifying
    @Query("update JobEventEntity e set e.stdout = null where e.id in :ids")
    int clearStdoutByIdIn(@Param("ids") Collection<Long> ids);
}
