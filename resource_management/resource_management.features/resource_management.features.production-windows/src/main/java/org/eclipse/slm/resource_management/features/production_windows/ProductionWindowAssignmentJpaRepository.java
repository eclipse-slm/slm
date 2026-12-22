package org.eclipse.slm.resource_management.features.production_windows;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ProductionWindowAssignmentJpaRepository extends JpaRepository<ProductionWindowAssignment, UUID> {

    List<ProductionWindowAssignment> findByProfileId(UUID profileId);
}
