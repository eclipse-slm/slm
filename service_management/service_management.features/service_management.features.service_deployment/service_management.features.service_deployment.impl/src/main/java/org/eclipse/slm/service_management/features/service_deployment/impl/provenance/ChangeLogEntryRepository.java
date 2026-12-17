package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ChangeLogEntryRepository extends JpaRepository<ChangeLogEntryEntity, Long> {

    List<ChangeLogEntryEntity> findByServiceInstanceIdOrderBySequenceAsc(UUID serviceInstanceId);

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
