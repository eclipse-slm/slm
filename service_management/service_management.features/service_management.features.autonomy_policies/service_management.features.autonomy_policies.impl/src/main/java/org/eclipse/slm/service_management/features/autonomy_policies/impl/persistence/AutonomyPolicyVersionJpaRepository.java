package org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence;

import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyPolicyStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AutonomyPolicyVersionJpaRepository extends JpaRepository<AutonomyPolicyVersionEntity, UUID> {

    List<AutonomyPolicyVersionEntity> findByPolicyIdOrderByVersionAsc(UUID policyId);

    Optional<AutonomyPolicyVersionEntity> findFirstByPolicyIdOrderByVersionDesc(UUID policyId);

    Optional<AutonomyPolicyVersionEntity> findByPolicyIdAndVersion(UUID policyId, int version);

    Optional<AutonomyPolicyVersionEntity> findByPolicyIdAndStatus(UUID policyId, AutonomyPolicyStatus status);

    List<AutonomyPolicyVersionEntity> findByStatus(AutonomyPolicyStatus status);
}
