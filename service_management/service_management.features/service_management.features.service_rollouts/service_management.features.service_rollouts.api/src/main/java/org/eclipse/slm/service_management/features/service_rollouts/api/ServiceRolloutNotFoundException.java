package org.eclipse.slm.service_management.features.service_rollouts.api;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.UUID;

@ResponseStatus(value = HttpStatus.NOT_FOUND)
public class ServiceRolloutNotFoundException extends Exception {

    public ServiceRolloutNotFoundException(UUID serviceRolloutId) {
        super("Service rollout with id '" + serviceRolloutId + "' not found");
    }
}
