package org.eclipse.slm.resource_management.features.production_windows;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ProductionWindowAuditJpaRepository extends JpaRepository<ProductionWindowAuditEntry, UUID> {

    List<ProductionWindowAuditEntry> findAllByOrderByOccurredAtDesc(Limit limit);

    List<ProductionWindowAuditEntry> findByResourceIdOrderByOccurredAtDesc(UUID resourceId, Limit limit);
}
