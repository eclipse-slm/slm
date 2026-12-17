package org.eclipse.slm.service_management.features.autonomy_policies.impl.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface AutonomyLevelJpaRepository extends JpaRepository<AutonomyLevelEntity, UUID> {

    /** Locks the level row until the end of the transaction, serializing evaluations of the same policy. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from AutonomyLevelEntity l where l.policyId = :policyId")
    Optional<AutonomyLevelEntity> findForUpdate(@Param("policyId") UUID policyId);
}
