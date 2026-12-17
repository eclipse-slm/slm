package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface JobGateProfileJpaRepository extends JpaRepository<JobGateProfile, UUID> {
}
