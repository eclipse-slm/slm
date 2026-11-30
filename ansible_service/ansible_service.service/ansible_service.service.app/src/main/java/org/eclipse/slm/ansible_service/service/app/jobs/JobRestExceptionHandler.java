package org.eclipse.slm.ansible_service.service.app.jobs;

import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.service.app.admin.AdminRestController;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Writes the {@link ErrorResponseException}s of {@link JobRestController} (400 invalid request, 409 cancel conflict,
 * 503 queue full) and {@link JobRejectedException}s (context of a new job could not be resolved, see
 * {@link #httpStatus}) as {@code application/problem+json} with their headers (e.g. {@code Retry-After}). Limited to
 * this controller: the interface {@code AnsibleJobsRestApi} keeps its typed {@code ResponseEntity<AnsibleJobDTO>}
 * return types, so the Feign client is unaffected (it decodes error responses by status, not by body type).
 */
@RestControllerAdvice(assignableTypes = {JobRestController.class, AdminRestController.class})
public class JobRestExceptionHandler {

    /** Additional property of the problem detail of a rejected job and of every 400 response. */
    static final String ERROR_CODE_PROPERTY = "errorCode";

    @ExceptionHandler(ErrorResponseException.class)
    public ResponseEntity<ProblemDetail> handle(ErrorResponseException e) {
        return ResponseEntity.status(e.getStatusCode())
                .headers(e.getHeaders())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(e.getBody());
    }

    /** The message of a {@link JobRejectedException} is sanitized and becomes the detail. */
    @ExceptionHandler(JobRejectedException.class)
    public ResponseEntity<ProblemDetail> handle(JobRejectedException e) {
        var status = httpStatus(e.getErrorCode());
        var problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setProperty(ERROR_CODE_PROPERTY, e.getErrorCode() == null ? null : e.getErrorCode().name());
        var response = ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (status == HttpStatus.SERVICE_UNAVAILABLE) {
            response.header(HttpHeaders.RETRY_AFTER, JobRestController.RETRY_AFTER_SECONDS);
        }
        return response.body(problem);
    }

    /** HTTP status of a job rejected with the given error code. */
    static HttpStatus httpStatus(AnsibleJobErrorCode errorCode) {
        if (errorCode == null) {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
        return switch (errorCode) {
            case RESOURCE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case INVALID_REQUEST, TOKEN_ACCESS_NOT_SUPPORTED -> HttpStatus.BAD_REQUEST;
            case SECRET_ACCESS_DENIED, AUTHORIZATION_FAILED -> HttpStatus.FORBIDDEN;
            case DEPENDENCY_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }
}
