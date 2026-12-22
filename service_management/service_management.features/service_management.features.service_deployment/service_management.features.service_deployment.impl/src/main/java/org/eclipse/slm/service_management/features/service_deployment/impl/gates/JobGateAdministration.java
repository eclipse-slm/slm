package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAssignment;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAuditAction;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAuditEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateProfile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Changes of the production window profiles and their assignments. Every change is entered in the audit log
 * ({@link JobGateAuditEntry}) in the same transaction: a change that cannot be recorded does not happen. Requests
 * that change nothing leave no entry.
 */
@Component
public class JobGateAdministration {

    private final JobGateProfileJpaRepository profileRepository;
    private final JobGateAssignmentJpaRepository assignmentRepository;
    private final GatedServiceJobJpaRepository gatedJobRepository;
    private final JobGateAuditJpaRepository auditRepository;

    public JobGateAdministration(JobGateProfileJpaRepository profileRepository,
                                 JobGateAssignmentJpaRepository assignmentRepository,
                                 GatedServiceJobJpaRepository gatedJobRepository,
                                 JobGateAuditJpaRepository auditRepository) {
        this.profileRepository = profileRepository;
        this.assignmentRepository = assignmentRepository;
        this.gatedJobRepository = gatedJobRepository;
        this.auditRepository = auditRepository;
    }

    @Transactional
    public JobGateProfile createProfile(JobGateProfile profile, Authentication caller) {
        var created = new JobGateProfile();
        copy(profile, created);
        JobGatesRestController.validate(created);
        var saved = this.profileRepository.save(created);
        this.record(JobGateAuditAction.PROFILE_CREATED, saved.getId(), null, describe(settings(saved)), caller);
        return saved;
    }

    @Transactional
    public JobGateProfile updateProfile(UUID profileId, JobGateProfile profile, Authentication caller) {
        var existing = this.profile(profileId);
        var before = settings(existing);
        copy(profile, existing);
        JobGatesRestController.validate(existing);
        var saved = this.profileRepository.save(existing);
        var changes = changes(before, settings(saved));
        if (!changes.isEmpty()) {
            this.record(JobGateAuditAction.PROFILE_UPDATED, profileId, null, changes, caller);
        }
        return saved;
    }

    @Transactional
    public void deleteProfile(UUID profileId, Authentication caller) {
        var existing = this.profile(profileId);
        if (!this.assignmentRepository.findByProfileId(profileId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Profile is assigned to resources");
        }
        if (this.gatedJobRepository.findByState(GatedJobState.WAITING).stream()
                .anyMatch(j -> profileId.equals(j.getProfileId()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Jobs wait for this profile");
        }
        this.profileRepository.deleteById(profileId);
        this.record(JobGateAuditAction.PROFILE_DELETED, profileId, null, describe(settings(existing)), caller);
    }

    /** All assignments or none. */
    @Transactional
    public List<JobGateAssignment> assign(List<JobGateAssignment> assignments, Authentication caller) {
        var saved = new ArrayList<JobGateAssignment>();
        for (var assignment : assignments) {
            var resourceId = assignment.getResourceId();
            if (resourceId == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "resourceId is required");
            }
            var profile = this.profile(assignment.getProfileId());
            var previous = this.assignmentRepository.findById(resourceId).map(JobGateAssignment::getProfileId)
                    .orElse(null);
            saved.add(this.assignmentRepository.save(new JobGateAssignment(resourceId, profile.getId())));
            if (!profile.getId().equals(previous)) {
                this.record(JobGateAuditAction.PROFILE_ASSIGNED, profile.getId(), resourceId,
                        "profile: " + this.nameOf(previous) + " -> " + this.nameOf(profile.getId()), caller);
            }
        }
        return saved;
    }

    @Transactional
    public void unassign(UUID resourceId, Authentication caller) {
        var existing = this.assignmentRepository.findById(resourceId);
        if (existing.isEmpty()) {
            return;
        }
        var profileId = existing.get().getProfileId();
        this.assignmentRepository.deleteById(resourceId);
        this.record(JobGateAuditAction.PROFILE_UNASSIGNED, profileId, resourceId,
                "profile: " + this.nameOf(profileId) + " -> none", caller);
    }

    JobGateProfile profile(UUID profileId) {
        if (profileId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "profileId is required");
        }
        return this.profileRepository.findById(profileId).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "Production window profile '" + profileId + "' not found"));
    }

    private String nameOf(UUID profileId) {
        return profileId == null ? "none"
                : this.profileRepository.findById(profileId).map(JobGateProfile::getName).orElse("?")
                        + " (" + profileId + ")";
    }

    private void record(JobGateAuditAction action, UUID profileId, UUID resourceId, String details,
                        Authentication caller) {
        var actor = caller == null ? "unknown" : caller.getName();
        String actorName = null;
        if (caller instanceof JwtAuthenticationToken jwt) {
            actor = Objects.requireNonNullElse(jwt.getToken().getSubject(), actor);
            actorName = jwt.getToken().getClaimAsString("preferred_username");
        }
        this.auditRepository.save(new JobGateAuditEntry(UUID.randomUUID(), Instant.now(), action, actor, actorName,
                profileId, resourceId, details));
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

    /** The settings of a profile as text, in the order of {@link #copy}. */
    private static Map<String, String> settings(JobGateProfile profile) {
        var settings = new LinkedHashMap<String, String>();
        settings.put("name", profile.getName());
        settings.put("description", profile.getDescription());
        settings.put("calendarSemanticId", profile.getCalendarSemanticId());
        settings.put("windowVariables", String.valueOf(profile.getWindowVariables()));
        settings.put("nonProductionTime", String.valueOf(profile.getNonProductionTime()));
        settings.put("minRemainingWindowMinutes", String.valueOf(profile.getMinRemainingWindowMinutes()));
        settings.put("maxCalendarAgeMinutes", String.valueOf(profile.getMaxCalendarAgeMinutes()));
        settings.put("conditions", String.valueOf(profile.getConditions()));
        settings.put("timeoutMinutes", String.valueOf(profile.getTimeoutMinutes()));
        settings.put("pollIntervalSeconds", String.valueOf(profile.getPollIntervalSeconds()));
        return settings;
    }

    private static String describe(Map<String, String> settings) {
        return String.join("\n", settings.entrySet().stream().map(s -> s.getKey() + ": " + s.getValue()).toList());
    }

    private static String changes(Map<String, String> before, Map<String, String> after) {
        return String.join("\n", after.entrySet().stream()
                .filter(s -> !Objects.equals(before.get(s.getKey()), s.getValue()))
                .map(s -> s.getKey() + ": " + before.get(s.getKey()) + " -> " + s.getValue()).toList());
    }
}
