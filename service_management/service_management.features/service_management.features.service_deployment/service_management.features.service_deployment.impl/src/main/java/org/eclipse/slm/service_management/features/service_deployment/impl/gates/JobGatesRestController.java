package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.service.client.ResourceManagementClientFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmAdmin;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmUser;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAssignment;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateProfile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Production windows: profiles ({@link JobGateProfile}) and their assignment to resources. Profiles and assignments
 * are changed by admins only (the window protects the target, so the caller of a job must not be able to set it).
 */
@RestController
@RequestMapping(JobGatesRestController.BASE_PATH)
@Tag(name = "Production Windows")
public class JobGatesRestController {

    public static final String BASE_PATH = "/services/production-windows";

    private static final Pattern WINDOW_VARIABLE = Pattern.compile("X-[A-Z0-9-]+");

    private final JobGateProfileJpaRepository profileRepository;
    private final JobGateAssignmentJpaRepository assignmentRepository;
    private final GatedServiceJobJpaRepository gatedJobRepository;
    private final JobGateEvaluator evaluator;
    private final ResourceManagementClientFactory resourceManagementClientFactory;

    public JobGatesRestController(JobGateProfileJpaRepository profileRepository,
                                  JobGateAssignmentJpaRepository assignmentRepository,
                                  GatedServiceJobJpaRepository gatedJobRepository, JobGateEvaluator evaluator,
                                  ResourceManagementClientFactory resourceManagementClientFactory) {
        this.resourceManagementClientFactory = resourceManagementClientFactory;
        this.profileRepository = profileRepository;
        this.assignmentRepository = assignmentRepository;
        this.gatedJobRepository = gatedJobRepository;
        this.evaluator = evaluator;
    }

    @GetMapping("/profiles")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Get production window profiles")
    public ResponseEntity<List<JobGateProfile>> getProfiles() {
        return ResponseEntity.ok(this.profileRepository.findAll());
    }

    @GetMapping("/profiles/{profileId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Get a production window profile")
    public ResponseEntity<JobGateProfile> getProfile(@PathVariable("profileId") UUID profileId) {
        return ResponseEntity.ok(this.profile(profileId));
    }

    @PostMapping("/profiles")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Create a production window profile")
    public ResponseEntity<JobGateProfile> createProfile(@RequestBody JobGateProfile profile) {
        var created = new JobGateProfile();
        copy(profile, created);
        validate(created);
        return ResponseEntity.status(HttpStatus.CREATED).body(this.profileRepository.save(created));
    }

    @PutMapping("/profiles/{profileId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Update a production window profile (applies to waiting jobs at their next evaluation)")
    public ResponseEntity<JobGateProfile> updateProfile(@PathVariable("profileId") UUID profileId,
                                                        @RequestBody JobGateProfile profile) {
        var existing = this.profile(profileId);
        copy(profile, existing);
        validate(existing);
        return ResponseEntity.ok(this.profileRepository.save(existing));
    }

    @DeleteMapping("/profiles/{profileId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Delete a production window profile (409 while resources or waiting jobs use it)")
    public ResponseEntity<Void> deleteProfile(@PathVariable("profileId") UUID profileId) {
        this.profile(profileId);
        if (!this.assignmentRepository.findByProfileId(profileId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Profile is assigned to resources");
        }
        var waiting = this.gatedJobRepository.findByState(
                org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState.WAITING);
        if (waiting.stream().anyMatch(j -> profileId.equals(j.getProfileId()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Jobs wait for this profile");
        }
        this.profileRepository.deleteById(profileId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/assignments")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Get the production window profiles of the resources")
    public ResponseEntity<List<JobGateAssignment>> getAssignments() {
        return ResponseEntity.ok(this.assignmentRepository.findAll());
    }

    @PutMapping("/assignments")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Assign production window profiles to several resources at once")
    public ResponseEntity<List<JobGateAssignment>> setAssignments(@RequestBody List<JobGateAssignment> assignments) {
        for (var assignment : assignments) {
            if (assignment.getResourceId() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "resourceId is required");
            }
            this.profile(assignment.getProfileId());
        }
        return ResponseEntity.ok(this.assignmentRepository.saveAll(assignments));
    }

    @PutMapping("/assignments/{resourceId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Assign a production window profile to a resource")
    public ResponseEntity<JobGateAssignment> setAssignment(@PathVariable("resourceId") UUID resourceId,
                                                           @RequestBody JobGateAssignment assignment) {
        this.profile(assignment.getProfileId());
        return ResponseEntity.ok(this.assignmentRepository.save(new JobGateAssignment(resourceId, assignment.getProfileId())));
    }

    @DeleteMapping("/assignments/{resourceId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Remove the production window of a resource (waiting jobs keep their profile)")
    public ResponseEntity<Void> deleteAssignment(@PathVariable("resourceId") UUID resourceId) {
        if (this.assignmentRepository.existsById(resourceId)) {
            this.assignmentRepository.deleteById(resourceId);
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/resources/{resourceId}/state")
    @AuthorizedAsSlmUser
    @Operation(summary = "Whether the production window of a resource is open now (404 if it has none)")
    public ResponseEntity<JobGateEvaluator.Evaluation> getState(@PathVariable("resourceId") UUID resourceId) {
        // Admins, or users who can access the resource (asked with their own token; no access: as if no window)
        var jwt = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        if (!UserContext.fromJwt(jwt).isAdmin() && !this.mayAccessResource(resourceId, jwt)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource '" + resourceId + "' has no production window");
        }
        var assignment = this.assignmentRepository.findById(resourceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Resource '" + resourceId + "' has no production window"));
        return ResponseEntity.ok(this.evaluator.evaluate(resourceId, this.profile(assignment.getProfileId())));
    }

    private JobGateProfile profile(UUID profileId) {
        if (profileId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "profileId is required");
        }
        return this.profileRepository.findById(profileId).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "Production window profile '" + profileId + "' not found"));
    }

    private static void copy(JobGateProfile from, JobGateProfile to) {
        to.setName(from.getName());
        to.setDescription(from.getDescription());
        to.setCalendarSemanticId(from.getCalendarSemanticId());
        to.setWindowVariables(from.getWindowVariables());
        to.setNonProductionTime(from.getNonProductionTime());
        to.setMinRemainingWindowMinutes(from.getMinRemainingWindowMinutes());
        to.setMaxCalendarAgeMinutes(from.getMaxCalendarAgeMinutes());
        to.setConditions(from.getConditions());
        to.setTimeoutMinutes(from.getTimeoutMinutes());
        to.setPollIntervalSeconds(from.getPollIntervalSeconds());
    }

    /** A job waits at most 30 days: longer, the request it was authorised by is no longer current. */
    static final int MAX_TIMEOUT_MINUTES = 30 * 24 * 60;

    private boolean mayAccessResource(UUID resourceId, JwtAuthenticationToken jwt) {
        try {
            var client = this.resourceManagementClientFactory.createWithBearerTokenAuth(KeycloakTokenUtil.getToken(jwt));
            return client.resources().getResource(resourceId).getBody() != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void validate(JobGateProfile profile) {
        if (profile.getName() == null || profile.getName().isBlank()) {
            throw bad("name is required");
        }
        if (profile.getCalendarSemanticId() == null || profile.getCalendarSemanticId().isBlank()) {
            throw bad("calendarSemanticId is required");
        }
        for (var variable : profile.getWindowVariables()) {
            if (variable == null || !WINDOW_VARIABLE.matcher(variable).matches()) {
                throw bad("windowVariables must be iCalendar X- property names (e.g. X-MAINTENANCE), got '" + variable + "'");
            }
        }
        if (profile.getWindowVariables().isEmpty() && !profile.getNonProductionTime() && profile.getConditions().isEmpty()) {
            throw bad("A profile needs window variables, nonProductionTime or conditions");
        }
        if (profile.getTimeoutMinutes() <= 0 || profile.getTimeoutMinutes() > MAX_TIMEOUT_MINUTES) {
            throw bad("timeoutMinutes must be between 1 and " + MAX_TIMEOUT_MINUTES + " (30 days)");
        }
        if (profile.getPollIntervalSeconds() < 10) {
            throw bad("pollIntervalSeconds must be at least 10");
        }
        if (profile.getMinRemainingWindowMinutes() < 0) {
            throw bad("minRemainingWindowMinutes must not be negative");
        }
        if (profile.getMaxCalendarAgeMinutes() != null && profile.getMaxCalendarAgeMinutes() <= 0) {
            throw bad("maxCalendarAgeMinutes must be positive");
        }
        for (var condition : profile.getConditions()) {
            if (condition.getSubmodelSemanticId().isBlank() || condition.getIdShortPath().isBlank()) {
                throw bad("Conditions need submodelSemanticId and idShortPath");
            }
            if (condition.getValues().isEmpty()) {
                throw bad("Condition on '" + condition.getIdShortPath() + "' needs values");
            }
            if ((condition.getTimestampPath() == null) != (condition.getMaxAgeSeconds() == null)) {
                throw bad("Condition on '" + condition.getIdShortPath() + "': timestampPath and maxAgeSeconds go together");
            }
        }
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
