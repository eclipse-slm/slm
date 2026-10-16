package org.eclipse.slm.ansible_service.service.app.jobs;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.ansible_service.api.AnsibleJobsRestApi;
import org.eclipse.slm.ansible_service.api.AnsibleJobsRestApiConfig;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobCreateRequest;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobEventDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.AnsibleJobRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.JobEventRepository;
import org.eclipse.slm.ansible_service.service.app.persistence.JobLogChunkEntity;
import org.eclipse.slm.ansible_service.service.app.persistence.JobLogChunkRepository;
import org.eclipse.slm.ansible_service.service.app.security.CallerVerifier;
import org.eclipse.slm.ansible_service.service.app.security.JobAccessGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * REST API of the ansible_service. Jobs of other owners (or other issuers) are answered with 404 instead of 403, so it
 * is not visible whether a job id exists. Requests that are not authenticated with a JWT get 403.
 */
@RestController
@RequestMapping(AnsibleJobsRestApiConfig.BASE_PATH)
@Tag(name = AnsibleJobsRestApiConfig.TAG)
public class JobRestController implements AnsibleJobsRestApi {

    private static final Logger LOG = LoggerFactory.getLogger(JobRestController.class);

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
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @Override
    public List<AnsibleJobDTO> getJobs(UUID resourceId, AnsibleJobStatus status) {
        var auth = auth().orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        var jwt = auth.getToken();
        return this.jobService.list(jwt.getSubject(), jwt.getClaimAsString("iss"), this.accessGuard.isAdmin(auth))
                .stream()
                .filter(j -> resourceId == null || resourceId.equals(j.getResourceId()))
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
        return withAccessibleJob(jobId, j -> ResponseEntity.ok(this.logs.findByJobIdOrderBySequenceAsc(jobId).stream()
                .map(JobLogChunkEntity::getContent).collect(Collectors.joining())));
    }

    @Override
    public ResponseEntity<List<AnsibleJobEventDTO>> getJobEvents(UUID jobId) {
        return withAccessibleJob(jobId, j -> ResponseEntity.ok(this.events.findByJobIdOrderByCounterAsc(jobId).stream()
                .map(JobMapper::toDto).toList()));
    }

    @Override
    public ResponseEntity<AnsibleJobDTO> cancelJob(UUID jobId) {
        return withAccessibleJob(jobId, j -> this.jobService.cancel(j)
                ? ResponseEntity.accepted().body(JobMapper.toDto(j))
                : ResponseEntity.status(HttpStatus.CONFLICT).body(JobMapper.toDto(j)));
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
        var issuer = jwt.getClaimAsString("iss");
        return this.jobs.findById(jobId)
                .filter(j -> this.accessGuard.canAccess(j, subject, issuer, auth.get()))
                .map(action)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private static Optional<JwtAuthenticationToken> auth() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication instanceof JwtAuthenticationToken jwtAuth ? Optional.of(jwtAuth) : Optional.empty();
    }

    private static <T> ResponseEntity<T> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }
}
