package org.eclipse.slm.ansible_service.service.app.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface JobEventRepository extends JpaRepository<JobEventEntity, Long> {

    List<JobEventEntity> findByJobIdOrderByCounterAsc(UUID jobId);

    @Query("select coalesce(max(e.counter), 0) from JobEventEntity e where e.jobId = :jobId")
    int findMaxCounter(@Param("jobId") UUID jobId);
}
