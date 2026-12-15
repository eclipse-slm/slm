package org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(value = HttpStatus.BAD_REQUEST)
public class AutonomyPolicyInvalidException extends RuntimeException {

    public AutonomyPolicyInvalidException(String message) {
        super(message);
    }
}
