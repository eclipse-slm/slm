package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class DeviceAuditEventJpaRepositoryTest {

    @Autowired
    private DeviceAuditEventJpaRepository repository;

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
}
