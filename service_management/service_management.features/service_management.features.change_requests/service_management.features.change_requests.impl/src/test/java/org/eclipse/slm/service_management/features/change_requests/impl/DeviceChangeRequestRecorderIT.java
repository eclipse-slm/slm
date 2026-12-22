package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeControlSettings;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.spi.DeviceChangeRequests.DeviceChange;
import org.eclipse.slm.service_management.features.change_requests.api.RiskClass;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({ DeviceChangeRequestRecorder.class, LocalChangeActionHandler.class })
class DeviceChangeRequestRecorderIT {

    private static final Instant APPLIED_AT = Instant.parse("2026-12-15T10:00:00Z");
    private static final Instant DUE_AT = Instant.parse("2026-12-18T10:00:00Z");

    @Autowired
    private DeviceChangeRequestRecorder recorder;

    @Autowired
    private ChangeRequestJpaRepository repository;

    @MockitoBean
    private ChangeControlService changeControlService;

    @MockitoBean
    private RiskClassService riskClassService;

    @MockitoBean
    private ChangeRequestCompletion completion;

    private final UUID instanceId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(changeControlService.getSettings()).thenReturn(new ChangeControlSettings(false, true, 2, 24, 3));
        riskClass(2, 1, true);
        riskClass(3, 2, true);
    }

    private void riskClass(int level, int approvals, boolean agentsMayPropose) {
        var riskClass = new RiskClass(level, "Class " + level, null, approvals, Set.of("slm-approver"), Set.of(),
                agentsMayPropose, false);
        when(riskClassService.find(level)).thenReturn(Optional.of(riskClass));
        when(riskClassService.get(level)).thenReturn(riskClass);
    }

    private DeviceChange proposal(UUID id, String speed, Integer riskClass) {
        return new DeviceChange(id, "Change proposed by the device", null, UUID.randomUUID(), instanceId,
                UUID.randomUUID(), "device-subject", "slm-service-" + instanceId, "agent:tuner",
                List.of(new Change("speed", null, speed)), APPLIED_AT, null, riskClass,
                List.of("autonomy level PROPOSE_ONLY"), List.of("/users/owner"));
    }

    @Test
    void proposedChangeWaitsForAPerson() {
        var id = UUID.randomUUID();

        recorder.propose(proposal(id, "60", 3));

        var stored = repository.findById(id).orElseThrow();
        assertThat(stored.state).isEqualTo(ChangeRequestState.SUBMITTED);
        assertThat(stored.riskClass).isEqualTo(3);
        assertThat(stored.requiredApprovals).isEqualTo(2);
        assertThat(stored.approvals).isEmpty();
        assertThat(stored.escalationReasons).containsExactly("autonomy level PROPOSE_ONLY");
        assertThat(stored.contentHash).isNotBlank().isEqualTo(
                new LocalChangeActionHandler().contentHash(ChangeRequestMapper.toInternalDto(stored)));
        assertThat(recorder.findStatus(List.of(id)).get(id).state()).isEqualTo(ChangeRequestState.SUBMITTED);
    }

    @Test
    void deviceCannotLowerTheRiskClassAndUnknownClassesCountAsDefault() {
        var low = UUID.randomUUID();
        var unknown = UUID.randomUUID();
        recorder.propose(proposal(low, "60", 0));
        recorder.propose(proposal(unknown, "61", 9));

        assertThat(repository.findById(low).orElseThrow().riskClass).isEqualTo(2);
        assertThat(repository.findById(unknown).orElseThrow().riskClass).isEqualTo(2);
    }

    @Test
    void classesClosedToAgentsAreNotProposed() {
        riskClass(2, 1, false);
        var id = UUID.randomUUID();
        recorder.propose(proposal(id, "60", null));
        assertThat(repository.existsById(id)).isFalse();
    }

    @Test
    void theSameOpenChangeAndTooManyAreNotRecorded() {
        recorder.propose(proposal(UUID.randomUUID(), "0", null));
        var same = UUID.randomUUID();
        recorder.propose(proposal(same, "0", null));
        assertThat(repository.existsById(same)).isFalse();

        for (int i = 1; i < DeviceChangeRequestRecorder.MAX_OPEN_PER_INSTANCE; i++) {
            recorder.propose(proposal(UUID.randomUUID(), String.valueOf(i), null));
        }
        var tooMany = UUID.randomUUID();
        recorder.propose(proposal(tooMany, "999", null));
        assertThat(repository.existsById(tooMany)).isFalse();
        assertThat(repository.findByStateAndTargetServiceInstanceId(ChangeRequestState.SUBMITTED, instanceId))
                .hasSize(DeviceChangeRequestRecorder.MAX_OPEN_PER_INSTANCE);
    }

    private UUID executing() {
        var id = UUID.randomUUID();
        recorder.propose(proposal(id, "60", null));
        var stored = repository.findById(id).orElseThrow();
        stored.state = ChangeRequestState.EXECUTING;
        repository.saveAndFlush(stored);
        return id;
    }

    @Test
    void theReportedResultCompletesTheApprovedChange() {
        var id = executing();
        var event = UUID.randomUUID();

        assertThat(recorder.complete(id, instanceId, event, List.of(new Change("speed", null, "60")), true, "x".repeat(3000)))
                .isTrue();
        var detail = ArgumentCaptor.forClass(String.class);
        verify(completion).complete(eq(id), eq(true), detail.capture());
        assertThat(detail.getValue()).hasSizeLessThanOrEqualTo(2048).contains(event.toString());

        var stored = repository.findById(id).orElseThrow();
        stored.state = ChangeRequestState.SUCCEEDED;
        stored.executionDetail = detail.getValue();
        repository.saveAndFlush(stored);
        var applied = List.of(new Change("speed", null, "60"));
        assertThat(recorder.complete(id, instanceId, event, applied, true, null)).as("same event again").isTrue();
        assertThat(recorder.complete(id, instanceId, UUID.randomUUID(), applied, true, null))
                .as("an approval is used once").isFalse();
        verify(completion, times(1)).complete(any(), anyBoolean(), any());
    }

    @Test
    void aFailedChangeIsReported() {
        var id = executing();
        assertThat(recorder.complete(id, instanceId, UUID.randomUUID(), null, false, "health check failed")).isTrue();
        verify(completion).complete(eq(id), eq(false), startsWith("health check failed"));
    }

    @Test
    void resultsWithoutAMatchingApprovalAreRefused() {
        var id = executing();
        var applied = List.of(new Change("speed", null, "60"));
        assertThat(recorder.complete(id, UUID.randomUUID(), UUID.randomUUID(), applied, true, null)).as("other instance").isFalse();
        assertThat(recorder.complete(id, instanceId, UUID.randomUUID(), List.of(new Change("speed", null, "61")), true, null))
                .as("other value").isFalse();
        assertThat(recorder.complete(UUID.randomUUID(), instanceId, UUID.randomUUID(), applied, true, null)).as("unknown").isFalse();

        var submitted = UUID.randomUUID();
        recorder.propose(proposal(submitted, "70", null));
        assertThat(recorder.complete(submitted, instanceId, UUID.randomUUID(), List.of(new Change("speed", null, "70")), true, null))
                .as("not approved").isFalse();
        verifyNoInteractions(completion);
    }

    @Test
    void localChangesCannotBeRequestedThroughTheApi() {
        assertThatThrownBy(() -> new LocalChangeActionHandler().resolve(null, null)).hasMessageContaining("cannot be requested");
    }

    private DeviceChange change(UUID id, String title) {
        return new DeviceChange(id, title, "too slow", UUID.randomUUID(), instanceId, UUID.randomUUID(),
                "device-subject", "slm-service-" + instanceId, "agent:tuner", List.of(new Change("speed", null, "60")),
                APPLIED_AT, DUE_AT, null, List.of(), List.of("/users/owner"));
    }

    @Test
    void recordsASucceededChangeWithAPendingReview() {
        var id = UUID.randomUUID();

        recorder.recordApplied(change(id, "x".repeat(400)));

        var stored = repository.findById(id).orElseThrow();
        assertThat(stored.action).isEqualTo(ChangeRequestAction.LOCAL_CHANGE);
        assertThat(stored.state).isEqualTo(ChangeRequestState.SUCCEEDED);
        assertThat(stored.reviewStatus).isEqualTo(ReviewStatus.PENDING);
        assertThat(stored.reviewDueAt).isEqualTo(DUE_AT);
        assertThat(stored.requesterType).isEqualTo(RequesterType.AGENT);
        assertThat(stored.requesterSubject).isEqualTo("device-subject");
        assertThat(stored.riskClass).isEqualTo(2);
        assertThat(stored.title).hasSize(255);
        assertThat(stored.changes).containsExactly(new Change("speed", null, "60"));
        // not a policy: an overdue review must not lower the autonomy level of a policy for all its targets
        assertThat(stored.approvals).singleElement()
                .satisfies(a -> assertThat(a.approverRef()).doesNotStartWith("policy:"));
        assertThat(repository.findByTargetAndReviewStatus(instanceId, ReviewStatus.PENDING)).hasSize(1);
    }

    @Test
    void recordingTheSameEventAgainKeepsTheReview() {
        var id = UUID.randomUUID();
        recorder.recordApplied(change(id, "first"));
        var stored = repository.findById(id).orElseThrow();
        stored.reviewStatus = ReviewStatus.CONFIRMED;
        repository.saveAndFlush(stored);

        recorder.recordApplied(change(id, "second"));

        assertThat(repository.findById(id).orElseThrow().title).isEqualTo("first");
        assertThat(recorder.findStatus(List.of(id, UUID.randomUUID()))).hasSize(1)
                .hasEntrySatisfying(id, status -> assertThat(status.reviewStatus()).isEqualTo(ReviewStatus.CONFIRMED));
    }

    @Test
    void otherChangeRequestsAreNotGivenToDevices() {
        var id = UUID.randomUUID();
        recorder.recordApplied(change(id, "t"));
        var stored = repository.findById(id).orElseThrow();
        stored.action = ChangeRequestAction.UPDATE;
        repository.saveAndFlush(stored);

        assertThat(recorder.findStatus(List.of(id))).isEmpty();
    }
}
