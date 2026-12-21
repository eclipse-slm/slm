package org.eclipse.slm.resource_management.common.jobguard;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A job of the resource management on a resource under change control (409). */
@ResponseStatus(HttpStatus.CONFLICT)
public class ResourceUnderChangeControlException extends RuntimeException {

    public ResourceUnderChangeControlException(String message) {
        super(message);
    }
}
