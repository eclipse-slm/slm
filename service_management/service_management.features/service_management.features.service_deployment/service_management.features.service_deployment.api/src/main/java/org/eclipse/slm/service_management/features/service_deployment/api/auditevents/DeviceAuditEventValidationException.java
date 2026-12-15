package org.eclipse.slm.service_management.features.service_deployment.api.auditevents;

import java.util.List;

/** At least one event of a batch is invalid; nothing of the batch was stored. Answered with HTTP 400. */
public class DeviceAuditEventValidationException extends RuntimeException {

    private final transient List<DeviceAuditEventError> errors;

    public DeviceAuditEventValidationException(List<DeviceAuditEventError> errors) {
        super(errors.stream().map(DeviceAuditEventError::getIndex).distinct().count()
                + " of the submitted events are invalid, nothing of the batch was stored");
        this.errors = List.copyOf(errors);
    }

    public List<DeviceAuditEventError> getErrors() {
        return errors;
    }
}
