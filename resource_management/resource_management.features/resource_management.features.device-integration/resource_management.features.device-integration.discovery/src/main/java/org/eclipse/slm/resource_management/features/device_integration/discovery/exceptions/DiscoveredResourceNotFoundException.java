package org.eclipse.slm.resource_management.features.device_integration.discovery.exceptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(value = HttpStatus.NOT_FOUND)
public class DiscoveredResourceNotFoundException extends Exception {

    public DiscoveredResourceNotFoundException(String resultId) {
        super("Discovery result with id '" + resultId + "' not found");
    }

}
