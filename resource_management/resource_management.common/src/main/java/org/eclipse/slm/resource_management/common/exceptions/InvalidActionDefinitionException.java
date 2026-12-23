package org.eclipse.slm.resource_management.common.exceptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * An action definition (capability or profiler) is invalid, e.g. an Ansible action without repository or with a
 * playbook path outside the repository. Answered with HTTP 400.
 */
@ResponseStatus(value = HttpStatus.BAD_REQUEST)
public class InvalidActionDefinitionException extends IllegalArgumentException {

    public InvalidActionDefinitionException(String message) {
        super(message);
    }
}
