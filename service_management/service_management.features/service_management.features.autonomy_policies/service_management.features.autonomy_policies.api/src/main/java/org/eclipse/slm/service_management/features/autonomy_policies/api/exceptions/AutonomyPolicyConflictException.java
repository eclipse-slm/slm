package org.eclipse.slm.service_management.features.autonomy_policies.api.exceptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(value = HttpStatus.CONFLICT)
public class AutonomyPolicyConflictException extends RuntimeException {

    public AutonomyPolicyConflictException(String message) {
        super(message);
    }
}
