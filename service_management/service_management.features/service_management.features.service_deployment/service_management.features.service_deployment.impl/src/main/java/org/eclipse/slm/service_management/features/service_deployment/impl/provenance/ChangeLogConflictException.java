package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.UUID;

/** The same entryId was submitted with different content: the log is append-only, the entry is not replaced. */
@ResponseStatus(HttpStatus.CONFLICT)
public class ChangeLogConflictException extends RuntimeException {
    public ChangeLogConflictException(UUID entryId) {
        super("Change log entry '" + entryId + "' exists already with different content");
    }
}
