package org.eclipse.slm.ansible_service.service.app.jobs;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.ansible_service.api.AnsibleJobsRestApi;
import org.eclipse.slm.ansible_service.api.AnsibleJobsRestApiConfig;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobCreateRequest;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobEventDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.JobEventRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.JobLogChunkEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.JobLogChunkRepository;
import org.eclipse.slm.ansible_service.service.app.security.CallerVerifier;
import org.eclipse.slm.ansible_service.service.app.security.Issuers;
import org.eclipse.slm.ansible_service.service.app.security.JobAccessGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * REST API of the ansible_service. Jobs of other owners (or other issuers) are answered with 404 instead of 403, so it
 * is not visible whether a job id exists. Requests that are not authenticated with a JWT get 403.
 *
 * <p>Errors with a body are thrown as {@link ErrorResponseException} and written as {@code application/problem+json}
 * by {@link JobRestExceptionHandler}: 400 (invalid request, with {@code errorCode} INVALID_REQUEST), 409 (cancel not possible) and 503 (queue full, with
 * {@code Retry-After}). A {@link JobRejectedException} (the job's context could not be resolved when the job was
 * created; no job is stored) is mapped by its error code, see {@link JobRestExceptionHandler#httpStatus}.
 */
@RestController
@RequestMapping(AnsibleJobsRestApiConfig.BASE_PATH)
@Tag(name = AnsibleJobsRestApiConfig.TAG)
public class JobRestController implements AnsibleJobsRestApi {

    private static final Logger LOG = LoggerFactory.getLogger(JobRestController.class);

    static final String RETRY_AFTER_SECONDS = "30";
    static final String JOB_ALREADY_FINISHED = "Job already finished";
    static final String JOB_NOT_RUNNING_HERE = "Job is not running on this instance";

    private final JobService jobService;
    private final AnsibleJobRepository jobs;
    private final JobEventRepository events;
    private final JobLogChunkRepository logs;
    private final CallerVerifier callerVerifier;
    private final JobAccessGuard accessGuard;
    private final LogStreamHub hub;

    public JobRestController(JobService jobService, AnsibleJobRepository jobs, JobEventRepository events,
                             JobLogChunkRepository logs, CallerVerifier callerVerifier, JobAccessGuard accessGuard,
                             LogStreamHub hub) {
        this.jobService = jobService;
        this.jobs = jobs;
        this.events = events;
        this.logs = logs;
        this.callerVerifier = callerVerifier;
        this.accessGuard = accessGuard;
        this.hub = hub;
    }

    @Override
    public ResponseEntity<AnsibleJobDTO> createJob(String serviceAuthorization, AnsibleJobCreateRequest request) {
        var auth = auth();
        if (auth.isEmpty()) {
            return forbidden();
        }
        try {
            var identity = this.callerVerifier.verify(auth.get().getToken(), serviceAuthorization);
            var job = this.jobService.create(request, identity);
            return ResponseEntity.accepted().body(JobMapper.toDto(job));
        } catch (CallerVerifier.CallerNotAllowedException e) {
            LOG.debug("Job creation rejected: caller not allowed");
            return forbidden();
        } catch (JobQueueFullException e) {
            var problem = problem(HttpStatus.SERVICE_UNAVAILABLE, "Job queue full");
            problem.getHeaders().set(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
            throw problem;
        } catch (IllegalArgumentException e) {
            // messages of JobService.validate / RepoFetcher.validateRepoUrl never echo user-supplied values
            var problem = problem(HttpStatus.BAD_REQUEST, e.getMessage());
            problem.getBody().setProperty(JobRestExceptionHandler.ERROR_CODE_PROPERTY,
                    AnsibleJobErrorCode.INVALID_REQUEST.name());
            throw problem;
        }
    }

    @Override
    public List<AnsibleJobDTO> getJobs(UUID resourceId, AnsibleJobStatus status, String user, Instant since) {
        var auth = auth().orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        var jwt = auth.getToken();
        var admin = this.accessGuard.isAdmin(auth);
        // non-admins only ever see their own jobs, the user filter is ignored for them
        var owner = admin && user != null && !user.isBlank() ? user : null;
        return this.jobService.list(jwt.getSubject(), issuer(jwt), admin)
                .stream()
                .filter(j -> owner == null || owner.equals(j.getOwner()))
                .filter(j -> since == null || (j.getCreatedAt() != null && !j.getCreatedAt().isBefore(since)))
                .filter(j -> resourceId == null || j.getResourceIds().contains(resourceId))
                .filter(j -> status == null || status == j.getStatus())
                .map(JobMapper::toDto)
                .toList();
    }

    @Override
    public ResponseEntity<AnsibleJobDTO> getJob(UUID jobId) {
        return withAccessibleJob(jobId, j -> ResponseEntity.ok(JobMapper.toDto(j)));
    }

    @Override
    public ResponseEntity<String> getJobLogs(UUID jobId) {
        return withAccessibleJob(jobId, j -> {
            if (j.getLogsPurgedAt() != null) {
                // removed by the log retention: 200 with an empty body (as before for consumers that do not know the
                // headers), the headers tell that the log existed and when it was removed
                var response = ResponseEntity.ok()
                        .header(AnsibleJobsRestApiConfig.LOGS_PURGED_AT_HEADER, j.getLogsPurgedAt().toString());
                if (j.getLogRetentionDays() != null) {
                    response.header(AnsibleJobsRestApiConfig.LOG_RETENTION_DAYS_HEADER,
                            j.getLogRetentionDays().toString());
                }
                return response.body("");
            }
            return ResponseEntity.ok(this.logs.findByJobIdOrderBySequenceAsc(jobId).stream()
                    .map(JobLogChunkEntity::getContent).collect(Collectors.joining()));
        });
    }

    @Override
    public ResponseEntity<List<AnsibleJobEventDTO>> getJobEvents(UUID jobId) {
        return withAccessibleJob(jobId, j -> ResponseEntity.ok(this.events.findByJobIdOrderByCounterAsc(jobId).stream()
                .map(JobMapper::toDto).toList()));
    }

    @Override
    public ResponseEntity<AnsibleJobDTO> cancelJob(UUID jobId) {
        return withAccessibleJob(jobId, j -> {
            if (j.getStatus().isFinal()) {
                throw problem(HttpStatus.CONFLICT, JOB_ALREADY_FINISHED);
            }
            if (!this.jobService.cancel(j)) {
                throw problem(HttpStatus.CONFLICT, JOB_NOT_RUNNING_HERE);
            }
            return ResponseEntity.accepted().body(JobMapper.toDto(j));
        });
    }

    @GetMapping(value = "/{jobId}/logs/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Live log of a running job (Server-Sent Events: 'log' and final 'status')")
    public ResponseEntity<SseEmitter> streamJobLogs(@PathVariable(name = "jobId") UUID jobId) {
        return withAccessibleJob(jobId, j -> {
            var emitter = this.hub.subscribe(jobId);
            // re-read after subscribing: a job that finished between loading and subscribing is completed here
            var current = this.jobs.findById(jobId).map(AnsibleJobEntity::getStatus).orElse(j.getStatus());
            if (current.isFinal()) {
                this.hub.complete(jobId, current.name());
            }
            return ResponseEntity.ok(emitter);
        });
    }

    private <T> ResponseEntity<T> withAccessibleJob(UUID jobId, Function<AnsibleJobEntity, ResponseEntity<T>> action) {
        var auth = auth();
        if (auth.isEmpty()) {
            return forbidden();
        }
        var jwt = auth.get().getToken();
        var subject = jwt.getSubject();
        var issuer = issuer(jwt);
        return this.jobs.findById(jobId)
                .filter(j -> this.accessGuard.canAccess(j, subject, issuer, auth.get()))
                .map(action)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Issuer of the caller, normalised like the stored {@code ownerIssuer} (see {@link Issuers#normalize}). */
    private static String issuer(Jwt jwt) {
        return Issuers.normalize(jwt.getClaimAsString("iss"));
    }

    private static ErrorResponseException problem(HttpStatus status, String detail) {
        return new ErrorResponseException(status, ProblemDetail.forStatusAndDetail(status, detail), null);
    }

    private static Optional<JwtAuthenticationToken> auth() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication instanceof JwtAuthenticationToken jwtAuth ? Optional.of(jwtAuth) : Optional.empty();
    }

    private static <T> ResponseEntity<T> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }
}
