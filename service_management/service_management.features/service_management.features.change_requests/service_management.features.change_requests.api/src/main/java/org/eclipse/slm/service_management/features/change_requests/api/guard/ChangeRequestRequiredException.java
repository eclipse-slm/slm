package org.eclipse.slm.service_management.features.change_requests.api.guard;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class ChangeRequestRequiredException extends ResponseStatusException {

    public ChangeRequestRequiredException(String message) {
        super(HttpStatus.CONFLICT, message);
    }
}
