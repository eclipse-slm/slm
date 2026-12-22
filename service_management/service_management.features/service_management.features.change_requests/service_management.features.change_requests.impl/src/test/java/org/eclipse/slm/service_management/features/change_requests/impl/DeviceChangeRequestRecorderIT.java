package org.eclipse.slm.service_management.features.change_requests.impl;

import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeControlSettings;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.spi.DeviceChangeRequests.AppliedDeviceChange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import(DeviceChangeRequestRecorder.class)
class DeviceChangeRequestRecorderIT {

    private static final Instant APPLIED_AT = Instant.parse("2026-12-15T10:00:00Z");
    private static final Instant DUE_AT = Instant.parse("2026-12-18T10:00:00Z");

    @Autowired
    private DeviceChangeRequestRecorder recorder;

    @Autowired
    private ChangeRequestJpaRepository repository;

    @MockitoBean
    private ChangeControlService changeControlService;

    private final UUID instanceId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(changeControlService.getSettings()).thenReturn(new ChangeControlSettings(false, true, 2, 24, 3));
    }

    private AppliedDeviceChange change(UUID id, String title) {
        return new AppliedDeviceChange(id, title, "too slow", UUID.randomUUID(), instanceId, UUID.randomUUID(),
                "device-subject", "slm-service-" + instanceId, "agent:tuner", List.of(new Change("speed", null, "60")),
                APPLIED_AT, DUE_AT, List.of("/users/owner"));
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
        assertThat(recorder.findReviews(List.of(id, UUID.randomUUID()))).hasSize(1)
                .hasEntrySatisfying(id, review -> assertThat(review.status()).isEqualTo(ReviewStatus.CONFIRMED));
    }

    @Test
    void reviewsOfOtherChangeRequestsAreNotGivenToDevices() {
        var id = UUID.randomUUID();
        recorder.recordApplied(change(id, "t"));
        var stored = repository.findById(id).orElseThrow();
        stored.action = ChangeRequestAction.UPDATE;
        repository.saveAndFlush(stored);

        assertThat(recorder.findReviews(List.of(id))).isEmpty();
    }
}
