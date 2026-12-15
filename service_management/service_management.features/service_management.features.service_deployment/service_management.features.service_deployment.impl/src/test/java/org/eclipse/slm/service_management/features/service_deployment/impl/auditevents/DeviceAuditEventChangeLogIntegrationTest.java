package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActor;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogServiceImpl;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.CONFLICT;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.RECORDED;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.event;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.serviceAccountToken;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Device audit events with the real change log ({@link ChangeLogServiceImpl}) on MariaDB. */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ ChangeLogServiceImpl.class, DeviceAuditEventHandler.class, DeviceAuditEventValidator.class,
        DeviceAuditEventProperties.class })
// Every call commits on its own, as in the application (no request-wide transaction)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DeviceAuditEventChangeLogIntegrationTest {

    @Autowired DeviceAuditEventHandler handler;
    @Autowired ChangeLogServiceImpl changeLogService;
    @Autowired DeviceAuditEventJpaRepository repository;
    @MockitoBean ServiceInstancePersistence serviceInstancePersistence;

    private final UUID serviceInstanceId = UUID.randomUUID();
    private final org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken token =
            serviceAccountToken("edge-guard", List.of("/users/owner"));

    @BeforeEach
    void setUp() {
        when(serviceInstancePersistence.getById(eq(serviceInstanceId), any(UserContext.class)))
                .thenReturn(Optional.of(mock(ServiceInstance.class)));
    }

    @Test
    void acceptedEventIsInTheChangeLogAndAResendIsADuplicateEverywhere() throws Exception {
        var eventId = UUID.randomUUID();
        var event = event(eventId);
        event.setOccurredAt("2026-12-15T10:15:30.123456Z");

        var first = handler.ingest(serviceInstanceId, List.of(event), token);
        var second = handler.ingest(serviceInstanceId, List.of(event), token);

        assertThat(first.getAccepted()).containsExactly(eventId);
        assertThat(second.getDuplicates()).containsExactly(eventId);
        var entries = changeLogService.getEntries(serviceInstanceId);
        assertThat(entries).singleElement().satisfies(stored -> {
            assertThat(stored.getEntry().getEntryId()).isEqualTo(eventId);
            assertThat(stored.getEntry().getOccurredAt()).isEqualTo(Instant.parse("2026-12-15T10:15:30.123Z"));
            assertThat(stored.getEntry().getActor().getType()).isEqualTo(ChangeLogActorType.DEVICE);
            assertThat(stored.getEntry().getDetails())
                    .containsEntry("attempt", "2")
                    .containsEntry("submittedBy", "service-account-edge-guard");
        });
        assertThat(changeLogService.verify(serviceInstanceId)).isTrue();
        assertThat(repository.findById(eventId).orElseThrow().getChangeLogStatus()).isEqualTo(RECORDED);
    }

    @Test
    void retryOfAPendingEventIsIdenticalForTheChangeLog() throws Exception {
        var eventId = UUID.randomUUID();
        handler.ingest(serviceInstanceId, List.of(event(eventId)), token);
        // Simulate an append that failed after the event was stored
        var stored = repository.findById(eventId).orElseThrow();
        stored.setChangeLogStatus(
                org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.PENDING);
        repository.save(stored);

        var resent = event(eventId);
        resent.setDetails(Map.of("reason", "changed on the device"));
        var result = handler.ingest(serviceInstanceId, List.of(resent), token);

        assertThat(result.getDuplicates()).containsExactly(eventId);
        // The retry built from the stored event is a duplicate for the change log, not a conflict
        assertThat(repository.findById(eventId).orElseThrow().getChangeLogStatus()).isEqualTo(RECORDED);
        assertThat(changeLogService.getEntries(serviceInstanceId)).singleElement()
                .satisfies(e -> assertThat(e.getEntry().getDetails()).containsEntry("reason", "offline"));
    }

    @Test
    void conflictingChangeLogEntryKeepsTheEventAndDoesNotFailTheBatch() throws Exception {
        var eventId = UUID.randomUUID();
        changeLogService.append(serviceInstanceId, new ChangeLogEntry(eventId, Instant.now(), "SOMETHING_ELSE",
                new ChangeLogActor(ChangeLogActorType.HUMAN, "someone", null), null, null, null, null, List.of(),
                List.of(), null, null, null, null, null, Map.of()));
        var otherEventId = UUID.randomUUID();

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId), event(otherEventId)), token);

        assertThat(result.getAccepted()).containsExactly(eventId, otherEventId);
        assertThat(repository.findById(eventId).orElseThrow().getChangeLogStatus()).isEqualTo(CONFLICT);
        assertThat(repository.findById(otherEventId).orElseThrow().getChangeLogStatus()).isEqualTo(RECORDED);
        assertThat(changeLogService.getEntries(serviceInstanceId)).hasSize(2);
    }
}
