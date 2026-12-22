package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class DeviceAuditEventJpaRepositoryTest {

    @Autowired
    private DeviceAuditEventJpaRepository repository;

    @Autowired
    private TestEntityManager entityManager;

    private DeviceAuditEventEntity entity(UUID serviceInstanceId, String action, String occurredAt) {
        var entity = new DeviceAuditEventEntity(serviceInstanceId, UUID.randomUUID());
        entity.setOccurredAt(Instant.parse(occurredAt));
        entity.setReceivedAt(Instant.parse("2026-12-15T12:00:00Z"));
        entity.setSubmittedBy("service-account-edge-guard");
        entity.setAction(action);
        entity.setSummary("x".repeat(3000));
        entity.setDetails("{\"reason\":\"offline\"}");
        entity.setContentHash("0".repeat(64));
        return entity;
    }

    @Test
    void savesAndReadsBackAllFields() {
        var instanceId = UUID.randomUUID();
        var saved = repository.saveAndFlush(entity(instanceId, "LOCAL_ROLLBACK", "2026-12-15T10:15:30.123456Z"));

        var found = repository.findById(saved.getChangeLogEntryId()).orElseThrow();

        assertThat(found.getServiceInstanceId()).isEqualTo(instanceId);
        assertThat(found.getOccurredAt()).isEqualTo(Instant.parse("2026-12-15T10:15:30.123456Z"));
        assertThat(found.getSummary()).hasSize(3000);
        assertThat(found.getDetails()).isEqualTo("{\"reason\":\"offline\"}");
    }

    @Test
    void sameEventIdMayBeStoredForTwoInstances() {
        var eventId = UUID.randomUUID();
        var a = new DeviceAuditEventEntity(UUID.randomUUID(), eventId);
        var b = new DeviceAuditEventEntity(UUID.randomUUID(), eventId);
        for (var e : List.of(a, b)) {
            e.setOccurredAt(Instant.parse("2026-12-15T10:00:00Z"));
            e.setReceivedAt(Instant.parse("2026-12-15T12:00:00Z"));
            e.setSubmittedBy("sub");
            e.setAction("ESCALATED");
            e.setContentHash("0".repeat(64));
            repository.saveAndFlush(e);
        }

        assertThat(repository.countByServiceInstanceId(a.getServiceInstanceId())).isEqualTo(1);
        assertThat(repository.countByServiceInstanceId(b.getServiceInstanceId())).isEqualTo(1);
        assertThat(repository.findByChangeLogStatus(
                org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.PENDING,
                PageRequest.of(0, 10))).extracting(DeviceAuditEventEntity::getEventId).contains(eventId);
    }

    @Test
    void filtersByInstanceActionAndTime() {
        var instanceId = UUID.randomUUID();
        repository.save(entity(instanceId, "LOCAL_ROLLBACK", "2026-12-15T10:00:00Z"));
        repository.save(entity(instanceId, "LOCAL_ROLLBACK", "2026-12-15T11:00:00Z"));
        repository.save(entity(instanceId, "ESCALATED", "2026-12-15T11:30:00Z"));
        repository.save(entity(UUID.randomUUID(), "LOCAL_ROLLBACK", "2026-12-15T11:00:00Z"));
        repository.flush();
        var page = PageRequest.of(0, 10, Sort.by(Sort.Order.desc("occurredAt")));

        assertThat(repository.findAll(DeviceAuditEventJpaRepository.filter(instanceId, null, null, null), page)
                .getTotalElements()).isEqualTo(3);
        assertThat(repository.findAll(DeviceAuditEventJpaRepository.filter(instanceId, "LOCAL_ROLLBACK", null, null), page)
                .getTotalElements()).isEqualTo(2);
        var inWindow = repository.findAll(DeviceAuditEventJpaRepository.filter(instanceId, null,
                Instant.parse("2026-12-15T11:00:00Z"), Instant.parse("2026-12-15T11:30:00Z")), page);
        assertThat(inWindow.getContent()).singleElement()
                .satisfies(e -> assertThat(e.getOccurredAt()).isEqualTo(Instant.parse("2026-12-15T11:00:00Z")));
    }

    @Test
    void aNewEventWithAStoredIdIsInsertedAndFailsInsteadOfOverwritingTheRow() {
        var instanceId = UUID.randomUUID();
        var first = entity(instanceId, "LOCAL_ROLLBACK", "2026-12-15T10:00:00Z");
        repository.saveAndFlush(first);
        entityManager.clear();

        var second = new DeviceAuditEventEntity(instanceId, first.getEventId());
        second.setOccurredAt(Instant.parse("2026-12-15T10:00:00Z"));
        second.setReceivedAt(Instant.parse("2026-12-15T12:00:00Z"));
        second.setSubmittedBy("someone-else");
        second.setAction("OTHER");
        second.setContentHash("1".repeat(64));

        assertThatThrownBy(() -> repository.saveAndFlush(second)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void retryableAreThePendingWithAttemptsLeftAndBackoffPassedOldestFirst() {
        var instanceId = UUID.randomUUID();
        var now = Instant.parse("2026-12-15T12:00:00Z");
        var oldest = retryEntity(instanceId, "2026-12-15T09:00:00Z", DeviceAuditEventChangeLogStatus.PENDING, 2,
                Instant.parse("2026-12-15T11:59:00Z"));
        var newer = retryEntity(instanceId, "2026-12-15T11:00:00Z", DeviceAuditEventChangeLogStatus.PENDING, 0, null);
        var attemptsUsedUp = retryEntity(instanceId, "2026-12-15T08:00:00Z", DeviceAuditEventChangeLogStatus.PENDING,
                3, null);
        var inBackoff = retryEntity(instanceId, "2026-12-15T08:30:00Z", DeviceAuditEventChangeLogStatus.PENDING, 1,
                Instant.parse("2026-12-15T12:05:00Z"));
        var deadLetter = retryEntity(instanceId, "2026-12-15T07:00:00Z", DeviceAuditEventChangeLogStatus.FAILED, 3, null);
        repository.saveAllAndFlush(List.of(oldest, newer, attemptsUsedUp, inBackoff, deadLetter));
        entityManager.clear();

        var retryable = repository.findRetryable(DeviceAuditEventChangeLogStatus.PENDING, 3, now, PageRequest.of(0, 100))
                .stream().filter(e -> instanceId.equals(e.getServiceInstanceId())).toList();

        assertThat(retryable).extracting(DeviceAuditEventEntity::getEventId)
                .containsExactly(oldest.getEventId(), newer.getEventId());
        var stored = repository.findById(deadLetter.getChangeLogEntryId()).orElseThrow();
        assertThat(stored.getChangeLogStatus()).isEqualTo(DeviceAuditEventChangeLogStatus.FAILED);
        assertThat(stored.getChangeLogAttempts()).isEqualTo(3);
        assertThat(stored.getChangeLogLastError()).isEqualTo("boom");
    }

    @Test
    void deletesByReceiveTimeAndByInstance() {
        var instanceId = UUID.randomUUID();
        var otherInstanceId = UUID.randomUUID();
        var old = retryEntity(instanceId, "2025-12-01T00:00:00Z", DeviceAuditEventChangeLogStatus.RECORDED, 1, null);
        var recent = retryEntity(instanceId, "2026-12-01T00:00:00Z", DeviceAuditEventChangeLogStatus.RECORDED, 1, null);
        var other = retryEntity(otherInstanceId, "2026-12-01T00:00:00Z", DeviceAuditEventChangeLogStatus.RECORDED, 1, null);
        repository.saveAllAndFlush(List.of(old, recent, other));
        entityManager.clear();

        assertThat(repository.findServiceInstanceIds()).contains(instanceId, otherInstanceId).doesNotHaveDuplicates();
        assertThat(repository.deleteReceivedBefore(Instant.parse("2026-01-01T00:00:00Z"))).isEqualTo(1);
        assertThat(repository.existsById(old.getChangeLogEntryId())).isFalse();
        assertThat(repository.existsById(recent.getChangeLogEntryId())).isTrue();

        assertThat(repository.deleteOfServiceInstance(instanceId)).isEqualTo(1);
        assertThat(repository.countByServiceInstanceId(instanceId)).isZero();
        assertThat(repository.countByServiceInstanceId(otherInstanceId)).isEqualTo(1);
    }

    private DeviceAuditEventEntity retryEntity(UUID instanceId, String receivedAt, DeviceAuditEventChangeLogStatus status,
                                               int attempts, Instant nextAttemptAt) {
        var entity = entity(instanceId, "LOCAL_ROLLBACK", "2026-12-15T06:00:00Z");
        entity.setReceivedAt(Instant.parse(receivedAt));
        entity.setChangeLogStatus(status);
        entity.setChangeLogAttempts(attempts);
        entity.setChangeLogLastError("boom");
        entity.setChangeLogNextAttemptAt(nextAttemptAt);
        return entity;
    }
}
