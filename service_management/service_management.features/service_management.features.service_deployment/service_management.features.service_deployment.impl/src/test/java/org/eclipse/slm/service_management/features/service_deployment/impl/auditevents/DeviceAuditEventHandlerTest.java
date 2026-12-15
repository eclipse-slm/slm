package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventValidationException;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntryResult;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogConflictException;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.CONFLICT;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.PENDING;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.RECORDED;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.event;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.serviceAccountToken;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DeviceAuditEventHandlerTest {

    private static final Instant NOW = Instant.parse("2026-12-15T12:00:00Z");
    private static final String OWNER_GROUP = "/users/owner-uuid";

    private final UUID serviceInstanceId = UUID.randomUUID();
    private final JwtAuthenticationToken token = serviceAccountToken("edge-guard", List.of(OWNER_GROUP));

    private DeviceAuditEventJpaRepository repository;
    private ServiceInstancePersistence serviceInstancePersistence;
    private ChangeLogService changeLogService;
    private ObjectProvider<ChangeLogService> changeLogServiceProvider;
    private DeviceAuditEventProperties properties;
    private DeviceAuditEventHandler handler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(DeviceAuditEventJpaRepository.class);
        serviceInstancePersistence = mock(ServiceInstancePersistence.class);
        changeLogService = mock(ChangeLogService.class);
        changeLogServiceProvider = mock(ObjectProvider.class);
        when(changeLogServiceProvider.getIfAvailable()).thenReturn(changeLogService);
        properties = new DeviceAuditEventProperties();
        handler = new DeviceAuditEventHandler(repository, serviceInstancePersistence,
                new DeviceAuditEventValidator(properties), properties, changeLogServiceProvider,
                Clock.fixed(NOW, ZoneOffset.UTC));

        // The service account is member of the owner group of the instance
        when(serviceInstancePersistence.getById(eq(serviceInstanceId), any(UserContext.class)))
                .thenAnswer(invocation -> {
                    UserContext userContext = invocation.getArgument(1);
                    return userContext.getGroups().contains(OWNER_GROUP)
                            ? Optional.of(mock(ServiceInstance.class)) : Optional.empty();
                });
        when(repository.findById(any())).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(changeLogService.append(any(), any())).thenAnswer(invocation -> {
            ChangeLogEntry entry = invocation.getArgument(1);
            return new ChangeLogEntryResult(entry.getEntryId(), false, 1L);
        });
    }

    @Test
    void storesNewEventsAndAppendsThemToTheChangeLog() throws Exception {
        var eventId = UUID.randomUUID();

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getAccepted()).containsExactly(eventId);
        assertThat(result.getDuplicates()).isEmpty();

        var saved = ArgumentCaptor.forClass(DeviceAuditEventEntity.class);
        verify(repository).saveAndFlush(saved.capture());
        var entity = saved.getValue();
        assertThat(entity.getEventId()).isEqualTo(eventId);
        assertThat(entity.getServiceInstanceId()).isEqualTo(serviceInstanceId);
        assertThat(entity.getReceivedAt()).isEqualTo(NOW);
        assertThat(entity.getOccurredAt()).isEqualTo(Instant.parse("2026-12-15T10:15:30Z"));
        assertThat(entity.getSubmittedBy()).isEqualTo("service-account-edge-guard");
        assertThat(entity.getContentHash()).hasSize(64);
        assertThat(entity.getChangeLogStatus()).isEqualTo(RECORDED);

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLogService).append(eq(serviceInstanceId), entry.capture());
        assertThat(entry.getValue().getEntryId()).isEqualTo(eventId);
        assertThat(entry.getValue().getActor().getType()).isEqualTo(ChangeLogActorType.DEVICE);
        assertThat(entry.getValue().getActor().getSubject()).isEqualTo("service-account-edge-guard");
        assertThat(entry.getValue().getPolicy().getId()).isEqualTo("policy-1");
        assertThat(entry.getValue().getDetails()).containsEntry("reason", "offline").containsEntry("attempt", "2");
    }

    @Test
    void storedEventIsReportedAsDuplicateAndNotStoredAgain() throws Exception {
        var eventId = UUID.randomUUID();
        var event = event(eventId);
        var stored = storedEntity(eventId, handler.contentHash(serviceInstanceId,
                new DeviceAuditEventValidator(properties).validate(List.of(event)).get(0)), RECORDED);
        when(repository.findById(eventId)).thenReturn(Optional.of(stored));

        var result = handler.ingest(serviceInstanceId, List.of(event), token);

        assertThat(result.getAccepted()).isEmpty();
        assertThat(result.getDuplicates()).containsExactly(eventId);
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(changeLogService);
    }

    @Test
    void storedEventWithOtherContentIsStillADuplicateAndRetriedWithTheStoredContent() throws Exception {
        var eventId = UUID.randomUUID();
        when(repository.findById(eventId)).thenReturn(Optional.of(storedEntity(eventId, "other-hash", PENDING)));

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getDuplicates()).containsExactly(eventId);
        verify(repository, never()).saveAndFlush(any());
        // The pending append is retried with the stored event, never with the resent payload
        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLogService).append(eq(serviceInstanceId), entry.capture());
        assertThat(entry.getValue().getAction()).isEqualTo("LOCAL_ROLLBACK");
        assertThat(entry.getValue().getPolicy()).isNull();
    }

    @Test
    void duplicateOfAnEventOfAnotherInstanceIsNotRetried() throws Exception {
        var eventId = UUID.randomUUID();
        var stored = storedEntity(eventId, "other-hash", PENDING);
        stored.setServiceInstanceId(UUID.randomUUID());
        when(repository.findById(eventId)).thenReturn(Optional.of(stored));

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getDuplicates()).containsExactly(eventId);
        verifyNoInteractions(changeLogService);
    }

    @Test
    void changeLogConflictKeepsTheEventAndIsNotRetried() throws Exception {
        var eventId = UUID.randomUUID();
        var event = event(eventId);
        doThrow(new ChangeLogConflictException(eventId)).when(changeLogService).append(any(), any());

        var result = handler.ingest(serviceInstanceId, List.of(event), token);

        assertThat(result.getAccepted()).containsExactly(eventId);
        var saved = ArgumentCaptor.forClass(DeviceAuditEventEntity.class);
        verify(repository).saveAndFlush(saved.capture());
        var stored = saved.getValue();
        assertThat(stored.getChangeLogStatus()).isEqualTo(CONFLICT);
        verify(repository).save(stored);

        // Resubmit: duplicate, no further append
        when(repository.findById(eventId)).thenReturn(Optional.of(stored));
        handler.ingest(serviceInstanceId, List.of(event), token);
        verify(changeLogService, times(1)).append(any(), any());
    }

    @Test
    void sameEventIdTwiceInOneBatchIsStoredOnce() throws Exception {
        var eventId = UUID.randomUUID();

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId), event(eventId)), token);

        assertThat(result.getAccepted()).containsExactly(eventId);
        assertThat(result.getDuplicates()).containsExactly(eventId);
        verify(repository, times(1)).saveAndFlush(any());
    }

    @Test
    void concurrentlyStoredEventIsADuplicate() throws Exception {
        var eventId = UUID.randomUUID();
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getAccepted()).isEmpty();
        assertThat(result.getDuplicates()).containsExactly(eventId);
        verifyNoInteractions(changeLogService);
    }

    @Test
    void callerWithoutAccessToTheInstanceGetsNotFoundAndNothingIsStored() {
        var otherToken = serviceAccountToken("other-device", List.of("/users/someone-else"));

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), otherToken))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
        assertThatThrownBy(() -> handler.getEvents(serviceInstanceId, null, null, null, 0, 10, otherToken))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
        verifyNoInteractions(repository, changeLogService);
    }

    @Test
    void serviceAccountWithoutGroupsClaimHasNoAccess() {
        var tokenWithoutGroups = serviceAccountToken("edge-guard", List.of());

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), tokenWithoutGroups))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
    }

    @Test
    void invalidBatchStoresNothing() {
        var invalid = event(UUID.randomUUID());
        invalid.setOccurredAt(null);

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID()), invalid), token))
                .isInstanceOf(DeviceAuditEventValidationException.class);
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(changeLogService);
    }

    @Test
    void eventIsStoredWithoutChangeLogService() throws Exception {
        when(changeLogServiceProvider.getIfAvailable()).thenReturn(null);
        var eventId = UUID.randomUUID();

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId), event(UUID.randomUUID())), token);

        assertThat(result.getAccepted()).hasSize(2).contains(eventId);
        var saved = ArgumentCaptor.forClass(DeviceAuditEventEntity.class);
        verify(repository, times(2)).saveAndFlush(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(e -> assertThat(e.getChangeLogStatus()).isEqualTo(PENDING));
    }

    @Test
    void failingChangeLogDoesNotFailTheRequestAndIsRetriedOnResubmit() throws Exception {
        var eventId = UUID.randomUUID();
        var event = event(eventId);
        doThrow(new IllegalStateException("AAS not reachable")).when(changeLogService).append(any(), any());

        var result = handler.ingest(serviceInstanceId, List.of(event), token);

        assertThat(result.getAccepted()).containsExactly(eventId);
        var saved = ArgumentCaptor.forClass(DeviceAuditEventEntity.class);
        verify(repository).saveAndFlush(saved.capture());
        var stored = saved.getValue();
        assertThat(stored.getChangeLogStatus()).isEqualTo(PENDING);
        var firstEntry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLogService).append(eq(serviceInstanceId), firstEntry.capture());

        // Resubmit (later, other details): duplicate, the append is retried with the identical entry
        org.mockito.Mockito.reset(changeLogService);
        when(changeLogService.append(any(), any())).thenReturn(new ChangeLogEntryResult(eventId, false, 1L));
        when(repository.findById(eventId)).thenReturn(Optional.of(stored));
        var resent = event(eventId);
        resent.setDetails(Map.of("reason", "changed on the device"));

        var resubmit = handler.ingest(serviceInstanceId, List.of(resent), token);

        assertThat(resubmit.getDuplicates()).containsExactly(eventId);
        var retryEntry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLogService).append(eq(serviceInstanceId), retryEntry.capture());
        assertThat(retryEntry.getValue()).isEqualTo(firstEntry.getValue());
        assertThat(stored.getChangeLogStatus()).isEqualTo(RECORDED);
        verify(repository).save(stored);
    }

    @Test
    void getEventsCapsThePageSizeAndMapsStoredEvents() throws Exception {
        properties.setMaxPageSize(50);
        var eventId = UUID.randomUUID();
        var entity = storedEntity(eventId, "hash", RECORDED);
        entity.setDetails("{\"reason\":\"offline\"}");
        entity.setAdditionalFields("{\"sequence\":42}");
        var pageable = ArgumentCaptor.forClass(Pageable.class);
        when(repository.findAll(any(Specification.class), pageable.capture()))
                .thenAnswer(invocation -> new PageImpl<>(List.of(entity), invocation.getArgument(1), 1));

        var page = handler.getEvents(serviceInstanceId, "LOCAL_ROLLBACK", null, null, 0, 1000, token);

        assertThat(pageable.getValue().getPageSize()).isEqualTo(50);
        assertThat(page.getSize()).isEqualTo(50);
        assertThat(page.getTotalElements()).isEqualTo(1);
        var item = page.getItems().get(0);
        assertThat(item.getEventId()).isEqualTo(eventId);
        assertThat(item.getDetails()).containsEntry("reason", "offline");
        assertThat(item.getAdditionalFields()).containsEntry("sequence", 42);
        assertThat(item.getChangeLogStatus()).isEqualTo(RECORDED);
    }

    @Test
    void submittedByFallsBackToTheSubject() {
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("t").header("alg", "none")
                .subject("subject-1").build();
        var tokenWithoutName = new JwtAuthenticationToken(jwt, List.of(), "");

        assertThat(DeviceAuditEventHandler.submittedBy(tokenWithoutName)).isEqualTo("subject-1");
    }

    private DeviceAuditEventEntity storedEntity(UUID eventId, String contentHash,
                                                DeviceAuditEventChangeLogStatus changeLogStatus) {
        var entity = new DeviceAuditEventEntity(eventId);
        entity.setServiceInstanceId(serviceInstanceId);
        entity.setOccurredAt(Instant.parse("2026-12-15T10:15:30Z"));
        entity.setReceivedAt(NOW.minusSeconds(3600));
        entity.setSubmittedBy("service-account-edge-guard");
        entity.setSource("edge-guard@host-1");
        entity.setAction("LOCAL_ROLLBACK");
        entity.setContentHash(contentHash);
        entity.setChangeLogStatus(changeLogStatus);
        entity.setDetails(null);
        return entity;
    }
}
