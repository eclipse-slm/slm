package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionUsage;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** A service offering version is in use as soon as a service instance was created from it. */
@Component
public class ServiceOfferingVersionInstanceUsage implements ServiceOfferingVersionUsage {

    private final ServiceInstanceJpaRepository serviceInstanceJpaRepository;

    public ServiceOfferingVersionInstanceUsage(ServiceInstanceJpaRepository serviceInstanceJpaRepository) {
        this.serviceInstanceJpaRepository = serviceInstanceJpaRepository;
    }

    @Override
    public boolean isInUse(UUID serviceOfferingVersionId) {
        return this.serviceInstanceJpaRepository.existsByServiceOfferingVersionId(serviceOfferingVersionId);
    }
}
