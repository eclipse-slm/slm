package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface JobGateAssignmentJpaRepository extends JpaRepository<JobGateAssignment, UUID> {

    List<JobGateAssignment> findByProfileId(UUID profileId);
}
