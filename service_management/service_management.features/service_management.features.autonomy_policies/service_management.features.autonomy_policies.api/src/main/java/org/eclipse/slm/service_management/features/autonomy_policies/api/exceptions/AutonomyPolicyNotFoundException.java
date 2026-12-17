package org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(value = HttpStatus.NOT_FOUND)
public class AutonomyPolicyNotFoundException extends RuntimeException {

    public AutonomyPolicyNotFoundException(String message) {
        super(message);
    }
}
