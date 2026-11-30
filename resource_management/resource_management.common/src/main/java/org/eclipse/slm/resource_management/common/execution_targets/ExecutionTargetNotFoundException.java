package org.eclipse.slm.resource_management.common.execution_targets;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The requested resource or capability service does not exist (or is not visible to the caller). */
@ResponseStatus(value = HttpStatus.NOT_FOUND)
public class ExecutionTargetNotFoundException extends RuntimeException {

    public ExecutionTargetNotFoundException(String message) {
        super(message);
    }
}
