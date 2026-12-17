package org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface AutonomyLevelJpaRepository extends JpaRepository<AutonomyLevelEntity, UUID> {
}
