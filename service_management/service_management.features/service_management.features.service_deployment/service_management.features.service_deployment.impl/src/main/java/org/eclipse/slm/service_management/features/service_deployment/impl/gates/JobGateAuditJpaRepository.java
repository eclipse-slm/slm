package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAuditEntry;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface JobGateAuditJpaRepository extends JpaRepository<JobGateAuditEntry, UUID> {

    List<JobGateAuditEntry> findAllByOrderByOccurredAtDesc(Limit limit);

    List<JobGateAuditEntry> findByResourceIdOrderByOccurredAtDesc(UUID resourceId, Limit limit);
}
