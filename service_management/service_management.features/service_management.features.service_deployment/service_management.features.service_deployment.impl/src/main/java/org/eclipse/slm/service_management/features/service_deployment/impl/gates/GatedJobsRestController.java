package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.common.access.AccessMode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Service jobs that wait (or waited) for the production window of their resource. A user sees the jobs they requested
 * and those of service instances they can access; admins see all.
 */
@RestController
@RequestMapping(GatedJobsRestController.BASE_PATH)
@Tag(name = "Gated Service Jobs")
public class GatedJobsRestController {

    public static final String BASE_PATH = "/services/gated-jobs";

    private final GatedServiceJobJpaRepository gatedJobRepository;
    private final JobGateService jobGateService;
    private final ServiceInstancePersistence serviceInstancePersistence;

    public GatedJobsRestController(GatedServiceJobJpaRepository gatedJobRepository, JobGateService jobGateService,
                                   ServiceInstancePersistence serviceInstancePersistence) {
        this.gatedJobRepository = gatedJobRepository;
        this.jobGateService = jobGateService;
        this.serviceInstancePersistence = serviceInstancePersistence;
    }

    /** 200 if the job was started, 202 with the location of the gated job if it waits for the production window. */
    public static ResponseEntity<GatedServiceJob> acceptedOrOk(Optional<GatedServiceJob> gated) {
        return gated.map(job -> ResponseEntity
                        .accepted().location(URI.create(BASE_PATH + "/" + job.getId())).body(job))
                .orElseGet(() -> ResponseEntity.ok().build());
    }

    @GetMapping
    @AuthorizedAsSlmUser
    @Operation(summary = "Get gated service jobs, newest first (filters optional)")
    public ResponseEntity<List<GatedServiceJob>> getGatedJobs(
            @RequestParam(name = "state", required = false) GatedJobState state,
            @RequestParam(name = "serviceInstanceId", required = false) UUID serviceInstanceId,
            @RequestParam(name = "resourceId", required = false) UUID resourceId) {
        var jwt = jwt();
        List<GatedServiceJob> jobs;
        if (serviceInstanceId != null) {
            jobs = this.gatedJobRepository.findByServiceInstanceId(serviceInstanceId);
        } else if (resourceId != null) {
            jobs = this.gatedJobRepository.findByResourceId(resourceId);
        } else if (state != null) {
            jobs = this.gatedJobRepository.findByState(state);
        } else {
            jobs = this.gatedJobRepository.findAll();
        }
        return ResponseEntity.ok(jobs.stream()
                .filter(j -> state == null || j.getState() == state)
                .filter(j -> this.mayAccess(j, jwt))
                .sorted(Comparator.comparing(GatedServiceJob::getCreated).reversed())
                .toList());
    }

    @GetMapping("/{gatedJobId}")
    @AuthorizedAsSlmUser
    @Operation(summary = "Get a gated service job")
    public ResponseEntity<GatedServiceJob> getGatedJob(@PathVariable("gatedJobId") UUID gatedJobId) {
        return ResponseEntity.ok(this.accessible(gatedJobId, jwt()));
    }

    @PostMapping("/{gatedJobId}/cancel")
    @AuthorizedAsSlmUser
    @Operation(summary = "Cancel a waiting gated service job (409 if it does not wait)")
    public ResponseEntity<GatedServiceJob> cancelGatedJob(@PathVariable("gatedJobId") UUID gatedJobId) {
        var jwt = jwt();
        var job = this.accessible(gatedJobId, jwt);
        if (!this.mayCancel(job, jwt)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an admin, the requester or a user who may "
                    + "run jobs on the service instance can cancel gated job '" + gatedJobId + "'; a job of a change "
                    + "request only an admin");
        }
        // agents, devices and callers without slm-operator never cancel (same rule as for starting jobs)
        this.jobGateService.checkMayChangeJobsOf(job);
        var cancelled = this.jobGateService.cancel(gatedJobId, KeycloakTokenUtil.getUserUuid(jwt))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok(cancelled);
    }

    private GatedServiceJob accessible(UUID gatedJobId, JwtAuthenticationToken jwt) {
        var job = this.gatedJobRepository.findById(gatedJobId)
                .filter(j -> this.mayAccess(j, jwt))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Gated job '" + gatedJobId + "' not found"));
        return job;
    }

    private boolean mayAccess(GatedServiceJob job, JwtAuthenticationToken jwt) {
        var userContext = UserContext.fromJwt(jwt);
        if (userContext.isAdmin() || job.getRequestedBy().equals(KeycloakTokenUtil.getUserUuid(jwt).toString())) {
            return true;
        }
        return job.getServiceInstanceId() != null && this.serviceInstancePersistence
                .getById(job.getServiceInstanceId(), userContext, AccessMode.READ).isPresent();
    }

    /**
     * Cancelling a job of a change request fails the approved change request: admins only. Other jobs: admins, the
     * requester, or users who may run jobs on the instance.
     */
    private boolean mayCancel(GatedServiceJob job, JwtAuthenticationToken jwt) {
        var userContext = UserContext.fromJwt(jwt);
        if (userContext.isAdmin()) {
            return true;
        }
        if (job.getChangeRequestId() != null) {
            return false;
        }
        if (job.getRequestedBy().equals(KeycloakTokenUtil.getUserUuid(jwt).toString())) {
            return true;
        }
        return job.getServiceInstanceId() != null && this.serviceInstancePersistence
                .getById(job.getServiceInstanceId(), userContext, AccessMode.EXECUTE).isPresent();
    }

    private static JwtAuthenticationToken jwt() {
        return (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
    }
}
