package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.Approval;
import org.eclipse.slm.service_management.features.change_requests.api.ApprovalDecision;
import org.eclipse.slm.service_management.features.change_requests.api.ApproverType;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;
import org.eclipse.slm.service_management.features.change_requests.api.Evidence;
import org.eclipse.slm.service_management.features.change_requests.api.EvidenceStatus;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.service_management.features.change_requests.api.ServiceOptionValueInput;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class ChangeRequestJpaRepositoryIT {

    @Autowired
    private ChangeControlSettingsJpaRepository settingsRepository;

    @Autowired
    private ResourceChangeControlJpaRepository resourceRepository;

    @Autowired
    private ChangeRequestJpaRepository repository;

    @Autowired
    private RiskClassJpaRepository riskClassRepository;

    @Test
    void storesAndQueriesChangeRequests() {
        var resource = UUID.randomUUID();
        var entity = new ChangeRequestEntity(UUID.randomUUID());
        entity.title = "Timeout";
        entity.type = ChangeRequestType.STANDARD;
        entity.action = ChangeRequestAction.UPDATE;
        entity.state = ChangeRequestState.EXECUTING;
        entity.targetResourceId = resource;
        entity.targetServiceInstanceId = UUID.randomUUID();
        entity.toVersionId = UUID.randomUUID();
        entity.createdAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        entity.changes = new java.util.ArrayList<>(List.of(new Change("timeout", "0", "5")));
        entity.evidence = new java.util.ArrayList<>(List.of(new Evidence("TWIN_TEST", EvidenceStatus.PASSED, "r", null)));
        entity.approvals = new java.util.ArrayList<>(List.of(new Approval(ApproverType.POLICY, "policy:p@1", "p",
                ApprovalDecision.APPROVED, null, Instant.now().truncatedTo(ChronoUnit.MILLIS))));
        entity.serviceOptionValues = new java.util.ArrayList<>(List.of(new ServiceOptionValueInput("env|PORT", 8080)));
        entity.jobIds.add("job-42");
        repository.saveAndFlush(entity);

        var loaded = repository.findByJobId("job-42").orElseThrow();
        assertThat(loaded.changes).containsExactly(new Change("timeout", "0", "5"));
        assertThat(loaded.evidence.get(0).status()).isEqualTo(EvidenceStatus.PASSED);
        assertThat(loaded.approvals.get(0).approverRef()).isEqualTo("policy:p@1");
        assertThat(loaded.serviceOptionValues.get(0).serviceOptionId()).isEqualTo("env|PORT");

        assertThat(repository.findByTarget(resource, EnumSet.of(ChangeRequestState.EXECUTING), Instant.EPOCH)).hasSize(1);
        assertThat(repository.findByTarget(resource, EnumSet.of(ChangeRequestState.DRAFT), Instant.EPOCH)).isEmpty();
        assertThat(repository.findByStateAndTargetServiceInstanceId(ChangeRequestState.EXECUTING,
                entity.targetServiceInstanceId)).hasSize(1);

        assertThat(repository.findByState(ChangeRequestState.EXECUTING)).extracting(c -> c.id).contains(entity.id);
        assertThat(repository.findByStateInAndArchivedFalseOrderByCreatedAtDesc(EnumSet.of(ChangeRequestState.EXECUTING)))
                .extracting(c -> c.id).contains(entity.id);
        assertThat(repository.findByStateInOrderByCreatedAtDesc(EnumSet.of(ChangeRequestState.DRAFT)))
                .extracting(c -> c.id).doesNotContain(entity.id);
        assertThat(repository.existsByRiskClassAndStateIn(entity.riskClass, RiskClassService.OPEN_STATES)).isTrue();
        assertThat(repository.existsByRiskClassAndStateIn(99, RiskClassService.OPEN_STATES)).isFalse();

        var usage = new ChangeRequestVersionUsage(repository);
        assertThat(usage.isInUse(entity.toVersionId)).isTrue();
        assertThat(usage.isInUse(UUID.randomUUID())).isFalse();
        loaded.state = ChangeRequestState.SUCCEEDED;
        repository.saveAndFlush(loaded);
        assertThat(usage.isInUse(entity.toVersionId)).isFalse();
    }

    private ChangeRequestEntity decided(UUID resource, Instant decidedAt, org.eclipse.slm.service_management.features
            .change_requests.api.ReviewStatus review) {
        var entity = new ChangeRequestEntity(UUID.randomUUID());
        entity.title = "t";
        entity.type = ChangeRequestType.STANDARD;
        entity.action = ChangeRequestAction.UPDATE;
        entity.state = ChangeRequestState.APPROVED;
        entity.targetResourceId = resource;
        entity.createdAt = decidedAt.minusSeconds(60);
        entity.decidedAt = decidedAt;
        entity.reviewStatus = review;
        return repository.save(entity);
    }

    @Test
    void findsTheResourcesUnderChangeControl() {
        var service = new ChangeControlService(settingsRepository, resourceRepository);
        var controlled = UUID.randomUUID();
        var exempt = UUID.randomUUID();
        var other = UUID.randomUUID();
        service.saveResourceSetting(controlled, true);
        service.saveResourceSetting(exempt, false);
        var all = List.of(controlled, exempt, other);
        assertThat(service.underChangeControl(all)).containsExactly(controlled);
        service.saveSettings(new org.eclipse.slm.service_management.features.change_requests.api.ChangeControlSettings(
                true, true, 1, 72, 1));
        assertThat(service.underChangeControl(all)).containsExactlyInAnyOrder(controlled, other);
        assertThat(service.isUnderChangeControl(other)).isTrue();
    }

    @Test
    void findsTheOpenChangeRequestOfAPlan() {
        var ids = new java.util.HashMap<ChangeRequestState, UUID>();
        for (var state : List.of(ChangeRequestState.SUBMITTED, ChangeRequestState.REJECTED)) {
            var entity = new ChangeRequestEntity(UUID.randomUUID());
            entity.title = "Install Docker";
            entity.type = ChangeRequestType.STANDARD;
            entity.action = ChangeRequestAction.RESOURCE_JOB;
            entity.state = state;
            entity.targetRef = "resource-job:7";
            entity.requesterSubject = "alice";
            entity.requesterType = org.eclipse.slm.service_management.features.change_requests.api.RequesterType.HUMAN;
            entity.createdAt = Instant.now();
            ids.put(state, repository.save(entity).id);
        }
        var open = List.of(ChangeRequestState.SUBMITTED, ChangeRequestState.EXECUTING);
        assertThat(repository.findByTargetRefAndStateIn("resource-job:7", open)).extracting(e -> e.id)
                .containsExactly(ids.get(ChangeRequestState.SUBMITTED));
        assertThat(repository.findByTargetRefAndStateIn("resource-job:8", open)).isEmpty();
    }

    @Test
    void historyQueriesAreBoundedByTheWindowAndThePendingReviews() {
        var resource = UUID.randomUUID();
        var now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        var NOT_REQUIRED = org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus.NOT_REQUIRED;
        var PENDING = org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus.PENDING;
        for (int i = 0; i < 200; i++) {
            decided(resource, now.minus(30 + i, ChronoUnit.DAYS), NOT_REQUIRED);
        }
        var recent = decided(resource, now.minusSeconds(120), NOT_REQUIRED);
        var pending = decided(resource, now.minus(10, ChronoUnit.DAYS), PENDING);
        var rollout = decided(null, now.minus(10, ChronoUnit.DAYS), PENDING);
        decided(null, now.minus(10, ChronoUnit.DAYS), NOT_REQUIRED);
        repository.flush();

        assertThat(repository.findWithoutSingleTargetByReviewStatus(PENDING)).extracting(c -> c.id)
                .containsExactly(rollout.id);
        assertThat(repository.findDecidedSince(now.minus(1, ChronoUnit.HOURS))).extracting(c -> c.id)
                .containsExactly(recent.id);
        assertThat(repository.findByTargetAndReviewStatus(resource, PENDING)).extracting(c -> c.id)
                .containsExactly(pending.id);
    }

    @Test
    void storesRiskClasses() {
        var service = new RiskClassService(riskClassRepository);
        service.seedDefaults();
        service.save(new RiskClass(1, "Param", null, 1, Set.of("shift-lead"), Set.of("/maintenance"), true, false));
        assertThat(service.getAll()).hasSize(4);
        assertThat(service.get(1).approverRoles()).containsExactly("shift-lead");
        assertThat(service.get(3).agentsMayPropose()).isFalse();
    }
}
