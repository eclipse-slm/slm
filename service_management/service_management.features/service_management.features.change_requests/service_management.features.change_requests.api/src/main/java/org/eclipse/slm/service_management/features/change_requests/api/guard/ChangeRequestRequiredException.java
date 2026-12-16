package org.eclipse.slm.service_management.features.change_requests.api.guard;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * The operation needs an approved change request. Answered with 409 and the header {@link #HEADER} so that clients
 * can tell it from other conflicts (e.g. a job already running) and offer to submit a change request.
 */
public class ChangeRequestRequiredException extends ResponseStatusException {

    public static final String HEADER = "SLM-Change-Request-Required";

    public ChangeRequestRequiredException(String message) {
        super(HttpStatus.CONFLICT, message);
    }

    @Override
    public HttpHeaders getHeaders() {
        var headers = new HttpHeaders();
        headers.add(HEADER, "true");
        return headers;
    }
}
