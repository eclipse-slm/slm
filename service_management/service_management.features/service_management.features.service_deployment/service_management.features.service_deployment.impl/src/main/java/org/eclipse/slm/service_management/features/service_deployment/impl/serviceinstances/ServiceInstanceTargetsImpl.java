package org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances;

import org.eclipse.slm.service_management.features.change_requests.api.spi.ServiceInstanceTargets;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/** Resource and service offering of a service instance, from the persisted instance (no access check). */
@Component
public class ServiceInstanceTargetsImpl implements ServiceInstanceTargets {

    private final ServiceInstancePersistence serviceInstancePersistence;

    public ServiceInstanceTargetsImpl(ServiceInstancePersistence serviceInstancePersistence) {
        this.serviceInstancePersistence = serviceInstancePersistence;
    }

    @Override
    public Optional<ServiceInstanceTarget> resolve(UUID serviceInstanceId) {
        if (serviceInstanceId == null) {
            return Optional.empty();
        }
        return this.serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId)
                .map(instance -> new ServiceInstanceTarget(instance.getId(), instance.getResourceId(),
                        instance.getServiceOfferingId(), instance.getServiceOfferingVersionId()));
    }
}
