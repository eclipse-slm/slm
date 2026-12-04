package org.eclipse.slm.resource_management.common.execution_targets;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.UUID;

/** The resource exists but has neither an IP address nor a hostname, so it cannot be used as Ansible target. */
@ResponseStatus(value = HttpStatus.UNPROCESSABLE_CONTENT)
public class ResourceWithoutAddressException extends RuntimeException {

    public ResourceWithoutAddressException(UUID resourceId) {
        super("Resource '" + resourceId + "' has no address (neither ip nor hostname)");
    }
}
