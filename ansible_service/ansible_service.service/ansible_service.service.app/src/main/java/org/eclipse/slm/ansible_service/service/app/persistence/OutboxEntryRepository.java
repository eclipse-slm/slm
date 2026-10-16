package org.eclipse.slm.ansible_service.service.app.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

public interface OutboxEntryRepository extends JpaRepository<OutboxEntryEntity, Long> {

    List<OutboxEntryEntity> findTop100BySentAtIsNullOrderByIdAsc();

    /** Deletes entries sent before {@code threshold} with one bulk statement (entries not sent yet are kept). */
    @Transactional
    @Modifying
    @Query("delete from OutboxEntryEntity e where e.sentAt < :threshold")
    int deleteSentBefore(@Param("threshold") Instant threshold);
}
