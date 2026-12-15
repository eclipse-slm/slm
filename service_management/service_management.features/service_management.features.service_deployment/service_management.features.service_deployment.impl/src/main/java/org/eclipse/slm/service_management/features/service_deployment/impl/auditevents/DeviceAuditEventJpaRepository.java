package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;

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
