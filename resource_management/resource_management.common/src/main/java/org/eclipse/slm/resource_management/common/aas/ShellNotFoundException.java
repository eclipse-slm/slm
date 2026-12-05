package org.eclipse.slm.resource_management.common.aas;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The AAS of a resource does not exist. Answered as 404 where it reaches a controller. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class ShellNotFoundException extends RuntimeException {

    public ShellNotFoundException(String shellId) {
        super("Shell with Id " + shellId + " does not exist");
    }
}
