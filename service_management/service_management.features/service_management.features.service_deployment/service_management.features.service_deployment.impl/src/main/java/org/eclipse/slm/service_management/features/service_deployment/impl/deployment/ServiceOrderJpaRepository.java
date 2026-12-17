package org.eclipse.slm.service_management.features.service_deployment.impl.deployment;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ServiceOrderJpaRepository extends JpaRepository<ServiceOrder, UUID>  {

    List<ServiceOrder> findByServiceInstanceId(UUID serviceInstanceId);

    boolean existsByServiceOfferingVersionIdAndServiceOrderResult(UUID serviceOfferingVersionId, ServiceOrderResult serviceOrderResult);

    List<ServiceOrder> findByVerificationState(org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState verificationState);

}

