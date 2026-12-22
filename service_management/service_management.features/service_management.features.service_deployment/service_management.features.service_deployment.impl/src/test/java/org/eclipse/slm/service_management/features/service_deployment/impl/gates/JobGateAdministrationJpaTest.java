package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAssignment;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAuditAction;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateAuditEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateProfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Limit;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.impl.ServiceJobTestData.jwt;

/** Without a test transaction: every call commits (or rolls back) like a request. */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = GatesTestApplication.class)
@Import(JobGateAdministration.class)
class JobGateAdministrationJpaTest {

    @Autowired
    private JobGateAdministration administration;
    @Autowired
    private JobGateProfileJpaRepository profiles;
    @Autowired
    private JobGateAssignmentJpaRepository assignments;
    @Autowired
    private JobGateAuditJpaRepository audit;

    private final JwtAuthenticationToken admin = jwt();
    private final UUID resourceId = UUID.randomUUID();

    @AfterEach
    void cleanUp() {
        audit.deleteAll();
        assignments.deleteAll();
        profiles.deleteAll();
    }

    private static JobGateProfile settings(String name, int timeoutMinutes) {
        var profile = new JobGateProfile();
        profile.setName(name);
        profile.setTimeoutMinutes(timeoutMinutes);
        return profile;
    }

    private List<JobGateAuditEntry> newestFirst() {
        return audit.findAllByOrderByOccurredAtDesc(Limit.of(10));
    }

    @Test
    void changesOfAProfileAreRecordedWithOldAndNewValues() {
        var id = administration.createProfile(settings("night", 60), admin).getId();
        administration.updateProfile(id, settings("night", 120), admin);
        administration.deleteProfile(id, admin);

        assertThat(newestFirst()).extracting(JobGateAuditEntry::getAction).containsExactly(
                JobGateAuditAction.PROFILE_DELETED, JobGateAuditAction.PROFILE_UPDATED, JobGateAuditAction.PROFILE_CREATED);
        assertThat(newestFirst()).allSatisfy(entry -> {
            assertThat(entry.getProfileId()).isEqualTo(id);
            assertThat(entry.getActor()).isEqualTo(admin.getToken().getSubject());
        });
        assertThat(newestFirst().get(1).getDetails()).isEqualTo("timeoutMinutes: 60 -> 120");
        assertThat(newestFirst().get(0).getDetails()).contains("name: night", "timeoutMinutes: 120");
    }

    @Test
    void assigningAndRemovingAWindowIsRecordedForTheResource() {
        var night = administration.createProfile(settings("night", 60), admin).getId();
        var weekend = administration.createProfile(settings("weekend", 60), admin).getId();
        administration.assign(List.of(new JobGateAssignment(resourceId, night)), admin);
        administration.assign(List.of(new JobGateAssignment(resourceId, weekend)), admin);
        administration.unassign(resourceId, admin);

        var entries = audit.findByResourceIdOrderByOccurredAtDesc(resourceId, Limit.of(10));
        assertThat(entries).extracting(JobGateAuditEntry::getAction).containsExactly(
                JobGateAuditAction.PROFILE_UNASSIGNED, JobGateAuditAction.PROFILE_ASSIGNED, JobGateAuditAction.PROFILE_ASSIGNED);
        assertThat(entries.get(0).getDetails()).isEqualTo("profile: weekend (" + weekend + ") -> none");
        assertThat(entries.get(1).getDetails()).isEqualTo("profile: night (" + night + ") -> weekend (" + weekend + ")");
        assertThat(assignments.findById(resourceId)).isEmpty();
    }

    @Test
    void requestsThatChangeNothingLeaveNoEntry() {
        var id = administration.createProfile(settings("night", 60), admin).getId();
        administration.assign(List.of(new JobGateAssignment(resourceId, id)), admin);
        var before = audit.count();

        administration.updateProfile(id, settings("night", 60), admin);
        administration.assign(List.of(new JobGateAssignment(resourceId, id)), admin);
        administration.unassign(UUID.randomUUID(), admin);

        assertThat(audit.count()).isEqualTo(before);
    }

    @Test
    void refusedChangesLeaveNeitherChangeNorEntry() {
        var id = administration.createProfile(settings("night", 60), admin).getId();
        var before = audit.count();

        assertThatThrownBy(() -> administration.updateProfile(id, settings("night", 0), admin))
                .isInstanceOf(ResponseStatusException.class);
        // the second assignment is invalid: the first one is not kept either
        assertThatThrownBy(() -> administration.assign(List.of(new JobGateAssignment(resourceId, id),
                new JobGateAssignment(UUID.randomUUID(), UUID.randomUUID())), admin))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(audit.count()).isEqualTo(before);
        assertThat(profiles.findById(id).orElseThrow().getTimeoutMinutes()).isEqualTo(60);
        assertThat(assignments.findById(resourceId)).isEmpty();
    }
}
