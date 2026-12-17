package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface InstanceProvenanceRepository extends JpaRepository<InstanceProvenanceEntity, UUID> {

    List<InstanceProvenanceEntity> findByStateInAndStateChangedAtBefore(java.util.Collection<String> states, Instant before);
}
