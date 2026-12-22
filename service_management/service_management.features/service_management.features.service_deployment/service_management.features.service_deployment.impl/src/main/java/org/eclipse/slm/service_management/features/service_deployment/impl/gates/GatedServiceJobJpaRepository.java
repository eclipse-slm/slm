package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface GatedServiceJobJpaRepository extends JpaRepository<GatedServiceJob, UUID> {

    List<GatedServiceJob> findByState(GatedJobState state);

    List<GatedServiceJob> findByServiceInstanceIdAndState(UUID serviceInstanceId, GatedJobState state);

    List<GatedServiceJob> findByServiceInstanceId(UUID serviceInstanceId);

    List<GatedServiceJob> findByResourceId(UUID resourceId);

    List<GatedServiceJob> findByChangeRequestId(UUID changeRequestId);
}
