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

    /**
     * A new job on the instance (update, rollback, undeploy) ends the observation window of an earlier update: its
     * checks and an automatic rollback would otherwise act on a state the instance no longer has.
     */
    default void abortPendingVerification(UUID serviceInstanceId) {
        for (var order : this.findByServiceInstanceId(serviceInstanceId)) {
            if (order.getVerificationState() == org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState.PENDING) {
                order.setVerificationState(org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState.ABORTED);
                this.save(order);
            }
        }
    }

    List<ServiceOrder> findByVerificationState(org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState verificationState);

}

