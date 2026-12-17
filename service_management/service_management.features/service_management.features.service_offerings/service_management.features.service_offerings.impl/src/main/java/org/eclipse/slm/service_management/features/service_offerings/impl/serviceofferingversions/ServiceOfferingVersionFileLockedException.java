package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.UUID;

@ResponseStatus(HttpStatus.CONFLICT)
public class ServiceOfferingVersionFileLockedException extends RuntimeException {
    public ServiceOfferingVersionFileLockedException(UUID serviceOfferingVersionId) {
        super("Service offering version " + serviceOfferingVersionId
                + " is already in use, its file cannot be replaced. Create a new version instead.");
    }
}
