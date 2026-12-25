package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.spi.VersionContentHash;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.exceptions.ServiceOfferingVersionNotFoundException;
import org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions.ServiceOfferingVersionHandler;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/** Content hash of a service offering version as the service offerings compute it (definition, files, options, ...). */
@Component
class ServiceOfferingVersionContentHash implements VersionContentHash {

    private final ServiceOfferingVersionHandler serviceOfferingVersionHandler;

    ServiceOfferingVersionContentHash(ServiceOfferingVersionHandler serviceOfferingVersionHandler) {
        this.serviceOfferingVersionHandler = serviceOfferingVersionHandler;
    }

    @Override
    public Optional<String> hashOf(UUID serviceOfferingId, UUID serviceOfferingVersionId) {
        if (serviceOfferingId == null || serviceOfferingVersionId == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(this.serviceOfferingVersionHandler
                    .getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId).getContentHash());
        } catch (ServiceOfferingNotFoundException | ServiceOfferingVersionNotFoundException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<String> hashOf(UUID serviceOfferingVersionId) {
        return serviceOfferingVersionId == null ? Optional.empty()
                : this.serviceOfferingVersionHandler.getContentHashOfVersion(serviceOfferingVersionId);
    }

    @Override
    public Optional<String> contentOf(UUID serviceOfferingId, UUID serviceOfferingVersionId) {
        if (serviceOfferingId == null || serviceOfferingVersionId == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions
                    .ServiceOfferingVersionContentHash.canonicalJson(this.serviceOfferingVersionHandler
                            .getServiceOfferingVersionById(serviceOfferingId, serviceOfferingVersionId)));
        } catch (ServiceOfferingNotFoundException | ServiceOfferingVersionNotFoundException e) {
            return Optional.empty();
        }
    }
}
