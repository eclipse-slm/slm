package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import java.util.UUID;

/** An external entry was submitted for a service instance the SLM does not know (neither live nor in the provenance). */
public class ChangeLogUnknownInstanceException extends RuntimeException {
    public ChangeLogUnknownInstanceException(UUID serviceInstanceId) {
        super("Service instance not found: " + serviceInstanceId);
    }
}
