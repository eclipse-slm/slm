package org.eclipse.slm.resource_management.features.profiler;

import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * The ansible_service rejected the job of a profiler. Answered with the mapped HTTP status: 400 for invalid requests,
 * 403 for authorization failures (401/403), 404 if something referenced was not found, 503 otherwise (service
 * unavailable, overloaded or failing).
 *
 * <p>Carries no cause: the message of {@link AnsibleJobRejectedException} is already sanitized.
 */
public class ProfilerRunRejectedException extends ResponseStatusException {

    private ProfilerRunRejectedException(HttpStatus status, String reason) {
        super(status, reason);
    }

    public static ProfilerRunRejectedException of(UUID profilerId, AnsibleJobRejectedException rejection) {
        return new ProfilerRunRejectedException(status(rejection.getHttpStatus()),
                "Profiler [id='" + profilerId + "'] could not be started: " + rejection.getMessage());
    }

    static HttpStatus status(int ansibleServiceStatus) {
        return switch (ansibleServiceStatus) {
            case 400 -> HttpStatus.BAD_REQUEST;
            case 401, 403 -> HttpStatus.FORBIDDEN;
            case 404 -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }
}
