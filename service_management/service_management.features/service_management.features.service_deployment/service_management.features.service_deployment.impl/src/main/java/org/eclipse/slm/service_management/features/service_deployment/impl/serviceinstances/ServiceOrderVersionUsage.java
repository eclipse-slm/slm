package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionUsage;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * A service offering version is in use while a service instance exists that an order for it was executed on
 * successfully. Such a version is immutable, so that a rollback to a version an instance has run on restores exactly
 * what ran there, without approval. After the instance is deleted (undeploy) nothing can roll back to it any more, the
 * version and its offering can be changed or deleted again.
 */
@Component
public class ServiceOrderVersionUsage implements ServiceOfferingVersionUsage {

    private final ServiceOrderJpaRepository serviceOrderJpaRepository;

    public ServiceOrderVersionUsage(ServiceOrderJpaRepository serviceOrderJpaRepository) {
        this.serviceOrderJpaRepository = serviceOrderJpaRepository;
    }

    @Override
    public boolean isInUse(UUID serviceOfferingVersionId) {
        return this.serviceOrderJpaRepository.existsOfExistingInstance(
                serviceOfferingVersionId, ServiceOrderResult.SUCCESSFULL);
    }
}
