package org.eclipse.slm.resource_management.common.aas;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A submodel does not exist (not in the Submodel Registry). Answered as 404 where it reaches a controller. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class SubmodelNotFoundException extends RuntimeException {

    public SubmodelNotFoundException(String submodelId) {
        super("Submodel with Id " + submodelId + " does not exist");
    }
}
