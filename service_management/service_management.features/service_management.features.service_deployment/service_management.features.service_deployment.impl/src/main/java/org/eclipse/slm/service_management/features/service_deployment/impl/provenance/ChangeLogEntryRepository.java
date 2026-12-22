package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ChangeLogEntryRepository extends JpaRepository<ChangeLogEntryEntity, Long> {

    List<ChangeLogEntryEntity> findByServiceInstanceIdOrderBySequenceAsc(UUID serviceInstanceId);

    /** Entries after a sequence, ascending (keyset paging: stable while old entries are pruned). */
    List<ChangeLogEntryEntity> findByServiceInstanceIdAndSequenceGreaterThanOrderBySequenceAsc(UUID serviceInstanceId, long sequence, Pageable page);

    /** Entries before a sequence, newest first. */
    List<ChangeLogEntryEntity> findByServiceInstanceIdAndSequenceLessThanOrderBySequenceDesc(UUID serviceInstanceId, long sequence, Pageable page);

    /** Highest sequence to prune: the newest entry older than the cutoff among the prunable ones. */
    @Query("select max(e.sequence) from ChangeLogEntryEntity e where e.serviceInstanceId = :id and e.sequence <= :maxSequence and e.receivedAt < :cutoff")
    Long findMaxSequenceReceivedBefore(@Param("id") UUID id, @Param("maxSequence") long maxSequence, @Param("cutoff") Instant cutoff);

    Optional<ChangeLogEntryEntity> findByServiceInstanceIdAndSequence(UUID serviceInstanceId, long sequence);

    Optional<ChangeLogEntryEntity> findFirstByServiceInstanceIdOrderBySequenceDesc(UUID serviceInstanceId);

    Optional<ChangeLogEntryEntity> findByServiceInstanceIdAndEntryId(UUID serviceInstanceId, UUID entryId);

    long countByServiceInstanceId(UUID serviceInstanceId);

    @Query("select distinct e.serviceInstanceId from ChangeLogEntryEntity e")
    List<UUID> findAllServiceInstanceIds();

    @Modifying
    @Query("delete from ChangeLogEntryEntity e where e.serviceInstanceId = :id and e.sequence <= :sequence")
    int deleteUpToSequence(@Param("id") UUID id, @Param("sequence") long sequence);

    @Modifying
    @Query("delete from ChangeLogEntryEntity e where e.serviceInstanceId = :id")
    int deleteAllOf(@Param("id") UUID id);
}
