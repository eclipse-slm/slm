package org.eclipse.slm.resource_management.features.production_windows;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Limit;
import org.springframework.security.oauth2.jwt.Jwt;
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

/** Without a test transaction: every call commits (or rolls back) like a request. */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = ProductionWindowsTestApplication.class)
@Import(ProductionWindowAdministration.class)
class ProductionWindowAdministrationJpaTest {

    @Autowired
    private ProductionWindowAdministration administration;
    @Autowired
    private ProductionWindowProfileJpaRepository profiles;
    @Autowired
    private ProductionWindowAssignmentJpaRepository assignments;
    @Autowired
    private ProductionWindowAuditJpaRepository audit;

    private final JwtAuthenticationToken admin = new JwtAuthenticationToken(Jwt.withTokenValue("t")
            .header("alg", "none").subject("admin-1").claim("preferred_username", "admin").build(), List.of(), "admin");
    private final UUID resourceId = UUID.randomUUID();

    @AfterEach
    void cleanUp() {
        audit.deleteAll();
        assignments.deleteAll();
        profiles.deleteAll();
    }

    private static ProductionWindowProfile settings(String name, int timeoutMinutes) {
        var profile = new ProductionWindowProfile();
        profile.setName(name);
        profile.setTimeoutMinutes(timeoutMinutes);
        return profile;
    }

    private List<ProductionWindowAuditEntry> newestFirst() {
        return audit.findAllByOrderByOccurredAtDesc(Limit.of(10));
    }

    @Test
    void changesOfAProfileAreRecordedWithOldAndNewValues() {
        var id = administration.createProfile(settings("night", 60), admin).getId();
        administration.updateProfile(id, settings("night", 120), admin);
        administration.deleteProfile(id, admin);

        assertThat(newestFirst()).extracting(ProductionWindowAuditEntry::getAction).containsExactly(
                ProductionWindowAuditAction.PROFILE_DELETED, ProductionWindowAuditAction.PROFILE_UPDATED, ProductionWindowAuditAction.PROFILE_CREATED);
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
        administration.assign(List.of(new ProductionWindowAssignment(resourceId, night)), admin);
        administration.assign(List.of(new ProductionWindowAssignment(resourceId, weekend)), admin);
        administration.unassign(resourceId, admin);

        var entries = audit.findByResourceIdOrderByOccurredAtDesc(resourceId, Limit.of(10));
        assertThat(entries).extracting(ProductionWindowAuditEntry::getAction).containsExactly(
                ProductionWindowAuditAction.PROFILE_UNASSIGNED, ProductionWindowAuditAction.PROFILE_ASSIGNED, ProductionWindowAuditAction.PROFILE_ASSIGNED);
        assertThat(entries.get(0).getDetails()).isEqualTo("profile: weekend (" + weekend + ") -> none");
        assertThat(entries.get(1).getDetails()).isEqualTo("profile: night (" + night + ") -> weekend (" + weekend + ")");
        assertThat(assignments.findById(resourceId)).isEmpty();
    }

    @Test
    void requestsThatChangeNothingLeaveNoEntry() {
        var id = administration.createProfile(settings("night", 60), admin).getId();
        administration.assign(List.of(new ProductionWindowAssignment(resourceId, id)), admin);
        var before = audit.count();

        administration.updateProfile(id, settings("night", 60), admin);
        administration.assign(List.of(new ProductionWindowAssignment(resourceId, id)), admin);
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
        assertThatThrownBy(() -> administration.assign(List.of(new ProductionWindowAssignment(resourceId, id),
                new ProductionWindowAssignment(UUID.randomUUID(), UUID.randomUUID())), admin))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(audit.count()).isEqualTo(before);
        assertThat(profiles.findById(id).orElseThrow().getTimeoutMinutes()).isEqualTo(60);
        assertThat(assignments.findById(resourceId)).isEmpty();
    }

    @Test
    void profileWithConditionsRoundTrip() {
        var profile = new ProductionWindowProfile(UUID.randomUUID());
        profile.setName("maintenance or idle");
        profile.setWindowVariables(List.of("X-MAINTENANCE", "X-BREAK"));
        profile.setConditions(List.of(new WindowCondition("urn:sm:state", "State", WindowConditionOperator.IN,
                List.of("IDLE", "STOPPED"), "LastUpdate", 120, "idle")));
        profile.setMaxCalendarAgeMinutes(30);
        profiles.saveAndFlush(profile);

        var found = profiles.findById(profile.getId()).orElseThrow();
        assertThat(found.getWindowVariables()).containsExactly("X-MAINTENANCE", "X-BREAK");
        assertThat(found.getConditions()).singleElement().satisfies(c -> {
            assertThat(c.getOperator()).isEqualTo(WindowConditionOperator.IN);
            assertThat(c.getValues()).containsExactly("IDLE", "STOPPED");
            assertThat(c.getMaxAgeSeconds()).isEqualTo(120);
        });
        assertThat(found.getMaxCalendarAgeMinutes()).isEqualTo(30);

        var resourceId = UUID.randomUUID();
        assignments.saveAndFlush(new ProductionWindowAssignment(resourceId, profile.getId()));
        assertThat(assignments.findByProfileId(profile.getId())).extracting(ProductionWindowAssignment::getResourceId)
                .containsExactly(resourceId);
    }
}
