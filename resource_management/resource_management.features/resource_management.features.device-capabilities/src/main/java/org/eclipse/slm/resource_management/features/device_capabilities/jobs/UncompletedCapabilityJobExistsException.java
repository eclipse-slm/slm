package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.UUID;

@ResponseStatus(value = HttpStatus.CONFLICT)
public class UncompletedCapabilityJobExistsException extends RuntimeException {

    public UncompletedCapabilityJobExistsException(UUID resourceId, UUID capabilityId, UUID capabilityJobId,
                                                   CapabilityJobState state) {
        super("Uncompleted capability job [id='" + capabilityJobId + "', state='" + state + "'] already exists for "
                + "resource [id='" + resourceId + "'] and capability [id='" + capabilityId + "']");
    }

}
