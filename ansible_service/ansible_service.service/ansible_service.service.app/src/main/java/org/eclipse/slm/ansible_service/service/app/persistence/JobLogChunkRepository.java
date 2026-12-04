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

public interface JobLogChunkRepository extends JpaRepository<JobLogChunkEntity, Long> {

    List<JobLogChunkEntity> findByJobIdOrderBySequenceAsc(UUID jobId);

    /** Ids of up to {@code page.getPageSize()} log chunks of the jobs {@code jobIds} (for deleting in batches). */
    @Query("select c.id from JobLogChunkEntity c where c.jobId in :jobIds order by c.id asc")
    List<Long> findIdsByJobIdIn(@Param("jobIds") Collection<UUID> jobIds, Pageable page);

    /** Deletes the log chunks {@code ids} with one bulk statement. */
    @Transactional
    @Modifying
    @Query("delete from JobLogChunkEntity c where c.id in :ids")
    int deleteByIdIn(@Param("ids") Collection<Long> ids);
}
