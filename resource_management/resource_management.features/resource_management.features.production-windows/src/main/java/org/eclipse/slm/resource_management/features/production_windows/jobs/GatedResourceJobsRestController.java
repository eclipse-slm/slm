package org.eclipse.slm.resource_management.features.production_windows.jobs;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.AccessControlService;
import org.eclipse.slm.common.access.AccessMode;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmOperator;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.resource_management.common.access.AccessControlObjectType;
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
 * Jobs of the resource management that wait (or waited) for the production windows of their resources. A user sees the
 * jobs they requested and those whose resources they can all access; admins see all.
 */
@RestController
@RequestMapping(GatedResourceJobsRestController.BASE_PATH)
@Tag(name = "Gated Resource Jobs")
public class GatedResourceJobsRestController {

    public static final String BASE_PATH = "/resources/gated-jobs";

    private final GatedResourceJobJpaRepository repository;
    private final ResourceJobGate gate;
    private final AccessControlService accessControlService;

    public GatedResourceJobsRestController(GatedResourceJobJpaRepository repository, ResourceJobGate gate,
                                           AccessControlService accessControlService) {
        this.repository = repository;
        this.gate = gate;
        this.accessControlService = accessControlService;
    }

    /** 202 with the location of the job that waits for the production window. */
    public static ResponseEntity<GatedResourceJob> accepted(GatedResourceJob job) {
        return ResponseEntity.accepted().location(URI.create(BASE_PATH + "/" + job.getId())).body(job);
    }

    @GetMapping
    @AuthorizedAsSlmUser
    @Operation(summary = "Get gated resource jobs, newest first (filters optional)")
    public ResponseEntity<List<GatedResourceJob>> getGatedResourceJobs(
            @RequestParam(name = "state", required = false) GatedResourceJobState state,
            @RequestParam(name = "resourceId", required = false) UUID resourceId) {
        var user = user();
        var jobs = state == null ? this.repository.findAll() : this.repository.findByState(state);
        return ResponseEntity.ok(jobs.stream()
                .filter(job -> resourceId == null || job.getResourceIds().contains(resourceId))
                .filter(job -> this.mayAccess(job, user, AccessMode.READ))
                .sorted(Comparator.comparing(GatedResourceJob::getCreated).reversed())
                .toList());
    }

    @GetMapping("/{gatedJobId}")
    @AuthorizedAsSlmUser
    @Operation(summary = "Get a gated resource job")
    public ResponseEntity<GatedResourceJob> getGatedResourceJob(@PathVariable("gatedJobId") UUID gatedJobId) {
        return ResponseEntity.ok(this.accessible(gatedJobId, user()));
    }

    @PostMapping("/{gatedJobId}/cancel")
    @AuthorizedAsSlmOperator
    @Operation(summary = "Cancel a waiting gated resource job (409 if it does not wait)")
    public ResponseEntity<GatedResourceJob> cancelGatedResourceJob(@PathVariable("gatedJobId") UUID gatedJobId) {
        var user = user();
        var job = this.accessible(gatedJobId, user);
        if (!this.mayAccess(job, user, AccessMode.WRITE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an admin, the requester or a user who may "
                    + "change all its resources can cancel gated job '" + gatedJobId + "'");
        }
        return ResponseEntity.ok(this.gate.cancel(job, user.getUserId()));
    }

    private GatedResourceJob accessible(UUID gatedJobId, UserContext user) {
        return Optional.of(gatedJobId).flatMap(this.repository::findById)
                .filter(job -> this.mayAccess(job, user, AccessMode.READ))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Gated job '" + gatedJobId + "' not found"));
    }

    private boolean mayAccess(GatedResourceJob job, UserContext user, AccessMode mode) {
        if (user.isAdmin() || job.getRequestedBy().equals(user.getUserId())) {
            return true;
        }
        // the id of a cluster is the id of its capability service
        return !job.getResourceIds().isEmpty() && job.getResourceIds().stream().allMatch(id ->
                this.accessControlService.hasAccess(AccessControlObjectType.RESOURCE, id, user, mode)
                || this.accessControlService.hasAccess(AccessControlObjectType.CAPABILITY_SERVICE, id, user, mode));
    }

    private static UserContext user() {
        return UserContext.fromJwt((JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication());
    }
}
