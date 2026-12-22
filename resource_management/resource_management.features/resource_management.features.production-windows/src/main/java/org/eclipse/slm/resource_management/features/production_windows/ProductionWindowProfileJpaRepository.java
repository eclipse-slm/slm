package org.eclipse.slm.resource_management.features.production_windows;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface ProductionWindowProfileJpaRepository extends JpaRepository<ProductionWindowProfile, UUID> {
}
