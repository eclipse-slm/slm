package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface DeviceAuditEventJpaRepository
        extends JpaRepository<DeviceAuditEventEntity, UUID>, JpaSpecificationExecutor<DeviceAuditEventEntity> {

    long countByServiceInstanceId(UUID serviceInstanceId);

    List<DeviceAuditEventEntity> findByChangeLogStatus(DeviceAuditEventChangeLogStatus status, Pageable pageable);

    /**
     * Events with the status (PENDING) that have attempts left and whose backoff has passed, oldest (receivedAt)
     * first. Rows that keep failing wait for their backoff and end as FAILED, so they never block newer rows.
     */
    @Query("select e from DeviceAuditEventEntity e where e.changeLogStatus = :status"
            + " and e.changeLogAttempts < :maxAttempts"
            + " and (e.changeLogNextAttemptAt is null or e.changeLogNextAttemptAt <= :now)"
            + " order by e.receivedAt asc, e.changeLogEntryId asc")
    List<DeviceAuditEventEntity> findRetryable(@Param("status") DeviceAuditEventChangeLogStatus status,
                                               @Param("maxAttempts") int maxAttempts,
                                               @Param("now") Instant now,
                                               Pageable pageable);

    /** Events whose change request is still to be recorded, newest first: one that keeps failing blocks no newer ones. */
    List<DeviceAuditEventEntity> findByChangeRequestToRecordTrueOrderByReceivedAtDesc(Pageable pageable);

    /** The service instances with stored events. */
    @Query("select distinct e.serviceInstanceId from DeviceAuditEventEntity e")
    List<UUID> findServiceInstanceIds();

    @Modifying
    @Transactional
    @Query("delete from DeviceAuditEventEntity e where e.receivedAt < :cutoff")
    int deleteReceivedBefore(@Param("cutoff") Instant cutoff);

    @Modifying
    @Transactional
    @Query("delete from DeviceAuditEventEntity e where e.serviceInstanceId = :serviceInstanceId")
    int deleteOfServiceInstance(@Param("serviceInstanceId") UUID serviceInstanceId);

    /** Events of the service instance, optionally filtered by action and by occurredAt in [from, to). */
    static Specification<DeviceAuditEventEntity> filter(UUID serviceInstanceId, String action, Instant from, Instant to) {
        return (root, query, cb) -> {
            var predicate = cb.equal(root.get("serviceInstanceId"), serviceInstanceId);
            if (action != null && !action.isBlank()) {
                predicate = cb.and(predicate, cb.equal(root.get("action"), action));
            }
            if (from != null) {
                predicate = cb.and(predicate, cb.greaterThanOrEqualTo(root.<Instant>get("occurredAt"), from));
            }
            if (to != null) {
                predicate = cb.and(predicate, cb.lessThan(root.<Instant>get("occurredAt"), to));
            }
            return predicate;
        };
    }
}
