package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface ChangeLogAnchorRepository extends JpaRepository<ChangeLogAnchorEntity, UUID> {
}
