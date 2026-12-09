package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.UUID;

@ResponseStatus(value = HttpStatus.NOT_FOUND)
public class CapabilityNotInstalledException extends RuntimeException {

    public CapabilityNotInstalledException(UUID resourceId, UUID capabilityId, String detail) {
        super("Capability [id='" + capabilityId + "'] is not installed on resource [id='" + resourceId + "']: " + detail);
    }
}
