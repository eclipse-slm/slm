package org.eclipse.slm.resource_management.common.target_runtime;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface TargetRuntimeJpaRepository extends JpaRepository<TargetRuntimeEntity, UUID> {
}
