package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActor;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogServiceImpl;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.InstanceProvenanceService;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.CONFLICT;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.RECORDED;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.OCCURRED_AT;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.event;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.serviceAccountToken;

/**
 * Device audit events with the real change log ({@link ChangeLogServiceImpl}) and the real provenance access
 * ({@link InstanceProvenanceService}) on MariaDB. The live instance check is mocked and finds nothing, i.e. the
 * instance is undeployed (or not visible live): access comes from the provenance only.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ ChangeLogServiceImpl.class, InstanceProvenanceService.class, DeviceAuditEventHandler.class,
        DeviceAuditEventValidator.class, DeviceAuditEventProperties.class, DeviceEventChangeRequests.class })
// Every call commits on its own, as in the application (no request-wide transaction)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DeviceAuditEventChangeLogIntegrationTest {

    private static final String OWNER_GROUP = "/users/owner";

    @Autowired DeviceAuditEventHandler handler;
    @Autowired ChangeLogServiceImpl changeLogService;
    @Autowired InstanceProvenanceService provenance;
    @Autowired DeviceAuditEventJpaRepository repository;
    @MockitoBean ServiceInstancePersistence serviceInstancePersistence;
    @MockitoBean org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository serviceOrderRepository;

    private final UUID serviceInstanceId = UUID.randomUUID();
    private final org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken token =
            serviceAccountToken(ServiceInstanceClientCredentialsIssuer.clientId(serviceInstanceId), List.of());

    @BeforeEach
    void setUp() {
        provenance.record(serviceInstanceId, UUID.randomUUID(), UUID.randomUUID(), InstanceProvenanceService.UNDEPLOYED,
                List.of(OWNER_GROUP));
    }

    private DeviceAuditEventChangeLogStatus status(UUID eventId) {
        return repository.findById(DeviceAuditEventIds.changeLogEntryId(serviceInstanceId, eventId)).orElseThrow()
                .getChangeLogStatus();
    }

    @Test
    void undeployedInstanceAcceptsEventsAndTheyAreInTheChangeLog() throws Exception {
        var eventId = UUID.randomUUID();
        var event = event(eventId);
        event.setOccurredAt(OCCURRED_AT.plusNanos(123456000).toString());
        var orderId = UUID.randomUUID();
        event.setOrderId(orderId.toString());
        var changeRequestId = UUID.randomUUID();
        var jobId = UUID.randomUUID();
        event.setChangeRequestId(changeRequestId.toString());
        event.setJobId(jobId.toString());

        var first = handler.ingest(serviceInstanceId, List.of(event), token);
        var second = handler.ingest(serviceInstanceId, List.of(event), token);

        assertThat(first.getAccepted()).containsExactly(eventId);
        assertThat(second.getDuplicates()).containsExactly(eventId);
        assertThat(changeLogService.getEntries(serviceInstanceId)).singleElement().satisfies(stored -> {
            assertThat(stored.getEntry().getEntryId())
                    .isEqualTo(DeviceAuditEventIds.changeLogEntryId(serviceInstanceId, eventId));
            assertThat(stored.getOrigin()).isEqualTo("EXTERNAL");
            assertThat(stored.getEntry().getOccurredAt()).isEqualTo(OCCURRED_AT.plusMillis(123));
            assertThat(stored.getEntry().getActor().getType()).isEqualTo(ChangeLogActorType.DEVICE);
            assertThat(stored.getEntry().getOrderId()).isEqualTo(orderId);
            assertThat(stored.getEntry().getRequestRef()).isNull();
            assertThat(stored.getEntry().getChangeRequestId()).isEqualTo(changeRequestId);
            assertThat(stored.getEntry().getJobId()).isEqualTo(jobId.toString());
            assertThat(stored.getEntry().getDetails())
                    .containsEntry("deviceEventId", eventId.toString())
                    .containsEntry("origin", "DEVICE_REPORT")
                    .containsEntry("attempt", "2");
        });
        assertThat(changeLogService.verify(serviceInstanceId)).isTrue();
        assertThat(status(eventId)).isEqualTo(RECORDED);
        var page = handler.getEvents(serviceInstanceId, null, null, null, 0, 10, token);
        assertThat(page.getItems()).singleElement().satisfies(item -> {
            assertThat(item.getChangeRequestId()).isEqualTo(changeRequestId);
            assertThat(item.getJobId()).isEqualTo(jobId);
        });
    }

    @Test
    void ownerGroupMemberThatIsNotTheInstancesClientIsRefused() {
        var ownerDevice = serviceAccountToken("edge-guard", List.of(OWNER_GROUP));

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), ownerDevice))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    void ownClientOfAnUnknownInstanceIsNotFound() {
        var unknownInstance = UUID.randomUUID();
        var client = serviceAccountToken(ServiceInstanceClientCredentialsIssuer.clientId(unknownInstance), List.of());

        assertThatThrownBy(() -> handler.ingest(unknownInstance, List.of(event(UUID.randomUUID())), client))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
    }

    @Test
    void sameEventIdForTwoInstancesGivesTwoEntries() throws Exception {
        var otherInstance = UUID.randomUUID();
        provenance.record(otherInstance, UUID.randomUUID(), UUID.randomUUID(), InstanceProvenanceService.DEPLOYED,
                List.of(OWNER_GROUP));
        var eventId = UUID.randomUUID();

        var otherInstancesClient = serviceAccountToken(ServiceInstanceClientCredentialsIssuer.clientId(otherInstance), List.of());
        assertThat(handler.ingest(serviceInstanceId, List.of(event(eventId)), token).getAccepted()).containsExactly(eventId);
        assertThat(handler.ingest(otherInstance, List.of(event(eventId)), otherInstancesClient).getAccepted())
                .containsExactly(eventId);

        assertThat(changeLogService.getEntries(serviceInstanceId)).hasSize(1);
        assertThat(changeLogService.getEntries(otherInstance)).hasSize(1);
    }

    @Test
    void pendingEventIsAppendedByTheRetryWithAnIdenticalEntry() throws Exception {
        var eventId = UUID.randomUUID();
        handler.ingest(serviceInstanceId, List.of(event(eventId)), token);
        // Simulate a lost status update after a successful append: the retry must be a duplicate, not a conflict
        var stored = repository.findById(DeviceAuditEventIds.changeLogEntryId(serviceInstanceId, eventId)).orElseThrow();
        stored.setChangeLogStatus(DeviceAuditEventChangeLogStatus.PENDING);
        repository.save(stored);

        assertThat(handler.appendPendingToChangeLog()).isGreaterThanOrEqualTo(1);

        assertThat(status(eventId)).isEqualTo(RECORDED);
        assertThat(changeLogService.getEntries(serviceInstanceId)).hasSize(1);
    }

    @Test
    void conflictingChangeLogEntryKeepsTheEventAndDoesNotFailTheBatch() throws Exception {
        var eventId = UUID.randomUUID();
        changeLogService.append(serviceInstanceId, new ChangeLogEntry(
                DeviceAuditEventIds.changeLogEntryId(serviceInstanceId, eventId), Instant.now(), "SOMETHING_ELSE",
                new ChangeLogActor(ChangeLogActorType.HUMAN, "someone", null), null, null, null, null, List.of(),
                List.of(), null, null, null, null, null, Map.of()));
        var otherEventId = UUID.randomUUID();

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId), event(otherEventId)), token);

        assertThat(result.getAccepted()).containsExactly(eventId, otherEventId);
        assertThat(status(eventId)).isEqualTo(CONFLICT);
        assertThat(status(otherEventId)).isEqualTo(RECORDED);
        assertThat(changeLogService.getEntries(serviceInstanceId)).hasSize(2);
    }
}
