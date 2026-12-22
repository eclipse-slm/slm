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

    /** As above, but only orders of service instances that still exist (the orders of deleted instances stay as history). */
    @org.springframework.data.jpa.repository.Query("""
            select count(o) > 0 from ServiceOrder o
            where o.serviceOfferingVersionId = :versionId and o.serviceOrderResult = :result
              and exists (select 1 from ServiceInstanceEntity i where i.id = o.serviceInstanceId)
            """)
    boolean existsOfExistingInstance(@org.springframework.data.repository.query.Param("versionId") UUID serviceOfferingVersionId,
                                     @org.springframework.data.repository.query.Param("result") ServiceOrderResult serviceOrderResult);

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

    /** Orders that installed exactly this content of the version and whose verification ended with one of the states. */
    List<ServiceOrder> findByServiceOfferingVersionIdAndContentHashAndVerificationStateIn(
            UUID serviceOfferingVersionId, String contentHash,
            java.util.Collection<org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState> states);

    List<ServiceOrder> findByVerificationState(org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState verificationState);

}

