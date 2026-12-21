package org.eclipse.slm.service_management.features.service_deployment.impl.jobs;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RunningServiceOperationRepository extends JpaRepository<RunningServiceOperationEntity, String> {
}
