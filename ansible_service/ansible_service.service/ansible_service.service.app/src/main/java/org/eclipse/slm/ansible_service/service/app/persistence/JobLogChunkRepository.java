package org.eclipse.slm.ansible_service.service.app.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface JobLogChunkRepository extends JpaRepository<JobLogChunkEntity, Long> {

    List<JobLogChunkEntity> findByJobIdOrderBySequenceAsc(UUID jobId);
}
