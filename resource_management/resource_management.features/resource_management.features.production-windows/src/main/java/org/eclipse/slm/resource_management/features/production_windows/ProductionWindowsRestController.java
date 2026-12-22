package org.eclipse.slm.resource_management.features.production_windows;

import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowStateRestApi;
import org.springframework.data.domain.Limit;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.security.core.context.SecurityContextHolder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmAdmin;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Production windows: profiles ({@link ProductionWindowProfile}) and their assignment to resources. Profiles and assignments
 * are changed by admins only (the window protects the target, so the caller of a job must not be able to set it).
 */
@RestController
@RequestMapping(ProductionWindowsRestController.BASE_PATH)
@Tag(name = ProductionWindowStateRestApi.TAG)
public class ProductionWindowsRestController {

    public static final String BASE_PATH = "/resources/production-windows";

    private static final Pattern WINDOW_VARIABLE = Pattern.compile("X-[A-Z0-9-]+");

    private final ProductionWindowProfileJpaRepository profileRepository;
    private final ProductionWindowAssignmentJpaRepository assignmentRepository;
    private final ProductionWindowAuditJpaRepository auditRepository;
    private final ProductionWindowAdministration administration;

    public ProductionWindowsRestController(ProductionWindowProfileJpaRepository profileRepository,
                                  ProductionWindowAssignmentJpaRepository assignmentRepository,
                                  ProductionWindowAuditJpaRepository auditRepository,
                                  ProductionWindowAdministration administration) {
        this.profileRepository = profileRepository;
        this.assignmentRepository = assignmentRepository;
        this.auditRepository = auditRepository;
        this.administration = administration;
    }

    @GetMapping("/profiles")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Get production window profiles")
    public ResponseEntity<List<ProductionWindowProfile>> getProfiles() {
        return ResponseEntity.ok(this.profileRepository.findAll());
    }

    @GetMapping("/profiles/{profileId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Get a production window profile")
    public ResponseEntity<ProductionWindowProfile> getProfile(@PathVariable("profileId") UUID profileId) {
        return ResponseEntity.ok(this.administration.profile(profileId));
    }

    @PostMapping("/profiles")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Create a production window profile")
    public ResponseEntity<ProductionWindowProfile> createProfile(@RequestBody ProductionWindowProfile profile) {
        return ResponseEntity.status(HttpStatus.CREATED).body(this.administration.createProfile(profile, caller()));
    }

    @PutMapping("/profiles/{profileId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Update a production window profile (applies to waiting jobs at their next evaluation)")
    public ResponseEntity<ProductionWindowProfile> updateProfile(@PathVariable("profileId") UUID profileId,
                                                        @RequestBody ProductionWindowProfile profile) {
        return ResponseEntity.ok(this.administration.updateProfile(profileId, profile, caller()));
    }

    @DeleteMapping("/profiles/{profileId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Delete a production window profile (409 while resources use it; jobs that still wait for it fail)")
    public ResponseEntity<Void> deleteProfile(@PathVariable("profileId") UUID profileId) {
        this.administration.deleteProfile(profileId, caller());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/assignments")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Get the production window profiles of the resources")
    public ResponseEntity<List<ProductionWindowAssignment>> getAssignments() {
        return ResponseEntity.ok(this.assignmentRepository.findAll());
    }

    @PutMapping("/assignments")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Assign production window profiles to several resources at once")
    public ResponseEntity<List<ProductionWindowAssignment>> setAssignments(@RequestBody List<ProductionWindowAssignment> assignments) {
        return ResponseEntity.ok(this.administration.assign(assignments, caller()));
    }

    @PutMapping("/assignments/{resourceId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Assign a production window profile to a resource")
    public ResponseEntity<ProductionWindowAssignment> setAssignment(@PathVariable("resourceId") UUID resourceId,
                                                           @RequestBody ProductionWindowAssignment assignment) {
        return ResponseEntity.ok(this.administration.assign(
                List.of(new ProductionWindowAssignment(resourceId, assignment.getProfileId())), caller()).get(0));
    }

    @DeleteMapping("/assignments/{resourceId}")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Remove the production window of a resource (waiting jobs keep their profile)")
    public ResponseEntity<Void> deleteAssignment(@PathVariable("resourceId") UUID resourceId) {
        this.administration.unassign(resourceId, caller());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/audit")
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Get the changes of production window profiles and assignments, newest first",
            description = "With resourceId only the changes of the assignment of this resource. limit: 1 to 1000.")
    public ResponseEntity<List<ProductionWindowAuditEntry>> getProductionWindowAudit(
            @RequestParam(name = "resourceId", required = false) UUID resourceId,
            @RequestParam(name = "limit", required = false, defaultValue = "100") int limit) {
        if (limit < 1 || limit > MAX_AUDIT_ENTRIES) {
            throw bad("limit must be between 1 and " + MAX_AUDIT_ENTRIES);
        }
        return ResponseEntity.ok(resourceId == null
                ? this.auditRepository.findAllByOrderByOccurredAtDesc(Limit.of(limit))
                : this.auditRepository.findByResourceIdOrderByOccurredAtDesc(resourceId, Limit.of(limit)));
    }

    static final int MAX_AUDIT_ENTRIES = 1000;

    private static Authentication caller() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    /** A job waits at most 30 days: longer, the request it was authorised by is no longer current. */
    static final int MAX_TIMEOUT_MINUTES = 30 * 24 * 60;

    static void validate(ProductionWindowProfile profile) {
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
