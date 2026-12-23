package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface GatedResourceJobJpaRepository extends JpaRepository<GatedResourceJob, UUID> {

    List<GatedResourceJob> findByState(GatedResourceJobState state);

    List<GatedResourceJob> findByFinishedAtIsNotNullAndPayloadRefIsNotNull();
}
