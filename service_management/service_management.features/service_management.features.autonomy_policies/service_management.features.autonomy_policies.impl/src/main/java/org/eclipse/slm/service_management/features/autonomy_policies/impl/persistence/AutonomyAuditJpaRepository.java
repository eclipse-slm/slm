package org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyAuditAction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface AutonomyAuditJpaRepository extends JpaRepository<AutonomyAuditEntity, UUID> {

    List<AutonomyAuditEntity> findByPolicyIdOrderByTimestampAsc(UUID policyId);

    java.util.Optional<AutonomyAuditEntity> findFirstByChangeRequestIdAndActionOrderByTimestampDesc(UUID changeRequestId,
                                                                                               AutonomyAuditAction action);
}
