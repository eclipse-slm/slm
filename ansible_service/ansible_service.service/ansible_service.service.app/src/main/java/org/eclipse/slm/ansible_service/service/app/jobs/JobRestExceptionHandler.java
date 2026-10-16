package org.eclipse.slm.ansible_service.service.app.jobs;

import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Writes the {@link ErrorResponseException}s of {@link JobRestController} (400 invalid request, 409 cancel conflict,
 * 503 queue full) as {@code application/problem+json} with their headers (e.g. {@code Retry-After}). Limited to this
 * controller: the interface {@code AnsibleJobsRestApi} keeps its typed {@code ResponseEntity<AnsibleJobDTO>} return
 * types, so the Feign client is unaffected (it decodes error responses by status, not by body type).
 */
@RestControllerAdvice(assignableTypes = JobRestController.class)
public class JobRestExceptionHandler {

    @ExceptionHandler(ErrorResponseException.class)
    public ResponseEntity<ProblemDetail> handle(ErrorResponseException e) {
        return ResponseEntity.status(e.getStatusCode())
                .headers(e.getHeaders())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(e.getBody());
    }
}
