package org.eclipse.slm.resource_management.features.capabilities.exceptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A capability with Ansible actions declares no playbook contract or one this SLM version does not support.
 * Answered with HTTP 422.
 */
public class InvalidPlaybookContractException extends ResponseStatusException {

    public InvalidPlaybookContractException(String reason) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, reason);
    }
}
