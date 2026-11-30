package org.eclipse.slm.resource_management.common.execution_targets;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The execution targets request is malformed (e.g. missing resource id, blank service name). */
@ResponseStatus(value = HttpStatus.BAD_REQUEST)
public class InvalidExecutionTargetsRequestException extends RuntimeException {

    public InvalidExecutionTargetsRequestException(String message) {
        super(message);
    }
}
