package org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(value = HttpStatus.FORBIDDEN)
public class AutonomyPolicyForbiddenException extends RuntimeException {

    public AutonomyPolicyForbiddenException(String message) {
        super(message);
    }
}
