package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.BAD_REQUEST)
public class ChangeLogReservedActionException extends IllegalArgumentException {
    public ChangeLogReservedActionException(String action) {
        super("Action '" + action + "' is reserved for the SLM");
    }
}
