package org.eclipse.slm.resource_management.features.profiler.gitimport;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class ProfilerImportException extends ResponseStatusException {

    public ProfilerImportException(HttpStatus status, String reason) {
        super(status, reason);
    }

    public ProfilerImportException(HttpStatus status, String reason, Throwable cause) {
        super(status, reason, cause);
    }
}
