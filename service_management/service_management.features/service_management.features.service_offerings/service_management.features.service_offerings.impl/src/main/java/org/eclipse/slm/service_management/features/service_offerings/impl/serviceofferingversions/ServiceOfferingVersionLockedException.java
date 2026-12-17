package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.UUID;

/**
 * A service offering version that is already in use (an order for it ran or is approved) is immutable, so a rollback
 * restores exactly what ran before: changing or deleting it is refused.
 */
@ResponseStatus(HttpStatus.CONFLICT)
public class ServiceOfferingVersionLockedException extends RuntimeException {
    public ServiceOfferingVersionLockedException(UUID serviceOfferingVersionId, String what) {
        super("Service offering version " + serviceOfferingVersionId + " is already in use, " + what
                + ". Create a new version instead.");
    }
}
