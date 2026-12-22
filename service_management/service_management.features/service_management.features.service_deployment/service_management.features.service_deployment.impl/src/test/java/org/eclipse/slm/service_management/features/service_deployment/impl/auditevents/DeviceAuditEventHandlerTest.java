package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.RecordedBy;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;
import org.eclipse.slm.service_management.features.change_requests.api.spi.DeviceChangeRequests;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventRateLimitException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventStorageException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventStorageLimitException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventValidationException;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntryResult;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.InstanceProvenanceAccess;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogConflictException;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogReservedActionException;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventBatchTooLargeException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.security.Principal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.CONFLICT;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.FAILED;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.PENDING;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.RECORDED;
import static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus.REJECTED;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.OCCURRED_AT;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.event;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.serviceAccountToken;
import static org.eclipse.slm.service_management.features.service_deployment.impl.auditevents.AuditEventTestData.userTokenWithoutDeviceRole;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DeviceAuditEventHandlerTest {

    private static final Instant NOW = OCCURRED_AT.plusSeconds(3600);
    private static final String OWNER_GROUP = "/users/owner-uuid";
    private static final String SUBJECT = "4a8f0a64-8a43-4f39-9b2f-6c3b0c1e2d11";

    private final UUID serviceInstanceId = UUID.randomUUID();
    /** Token of the instance's own client (slm-service-<id>, role slm-device), without any group. */
    private final JwtAuthenticationToken token = serviceAccountToken(
            ServiceInstanceClientCredentialsIssuer.clientId(serviceInstanceId), SUBJECT, List.of());

    private DeviceAuditEventJpaRepository repository;
    private ServiceInstancePersistence serviceInstancePersistence;
    private InstanceProvenanceAccess provenanceAccess;
    private ServiceOrderJpaRepository serviceOrderRepository;
    private ChangeLogService changeLogService;
    private ObjectProvider<ChangeLogService> changeLogServiceProvider;
    private DeviceAuditEventProperties properties;
    private DeviceChangeRequests deviceChangeRequests;
    private DeviceAuditEventHandler handler;

    private static boolean isOwner(Object principal) {
        return principal instanceof JwtAuthenticationToken jwt
                && UserContext.fromJwt(jwt).getGroups().contains(OWNER_GROUP);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(DeviceAuditEventJpaRepository.class);
        serviceInstancePersistence = mock(ServiceInstancePersistence.class);
        provenanceAccess = mock(InstanceProvenanceAccess.class);
        serviceOrderRepository = mock(ServiceOrderJpaRepository.class);
        when(serviceOrderRepository.findById(any())).thenReturn(Optional.empty());
        changeLogService = mock(ChangeLogService.class);
        changeLogServiceProvider = mock(ObjectProvider.class);
        when(changeLogServiceProvider.getIfAvailable()).thenReturn(changeLogService);
        properties = new DeviceAuditEventProperties();
        deviceChangeRequests = mock(DeviceChangeRequests.class);
        ObjectProvider<DeviceChangeRequests> deviceChangeRequestsProvider = mock(ObjectProvider.class);
        when(deviceChangeRequestsProvider.getIfAvailable()).thenReturn(deviceChangeRequests);
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        handler = new DeviceAuditEventHandler(repository, serviceInstancePersistence, provenanceAccess,
                serviceOrderRepository, new DeviceAuditEventValidator(properties, clock), properties, changeLogServiceProvider,
                new DeviceEventChangeRequests(deviceChangeRequestsProvider, serviceInstancePersistence), clock);

        // Owner group snapshot in the provenance; the live instance check grants the same
        when(provenanceAccess.exists(serviceInstanceId)).thenReturn(true);
        when(provenanceAccess.canAccess(eq(serviceInstanceId), any())).thenAnswer(i -> isOwner(i.getArgument(1)));
        when(serviceInstancePersistence.getById(eq(serviceInstanceId), any(UserContext.class)))
                .thenAnswer(i -> ((UserContext) i.getArgument(1)).getGroups().contains(OWNER_GROUP)
                        ? Optional.of(mock(ServiceInstance.class)) : Optional.empty());
        when(repository.findById(any())).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(changeLogService.append(any(), any())).thenAnswer(i -> {
            ChangeLogEntry entry = i.getArgument(1);
            return new ChangeLogEntryResult(entry.getEntryId(), false, 1L);
        });
    }

    private DeviceAuditEventEntity captureSaved() {
        var saved = ArgumentCaptor.forClass(DeviceAuditEventEntity.class);
        verify(repository).saveAndFlush(saved.capture());
        return saved.getValue();
    }

    @Test
    void storesNewEventsAndAppendsThemToTheChangeLog() throws Exception {
        var eventId = UUID.randomUUID();

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getAccepted()).containsExactly(eventId);
        assertThat(result.getDuplicates()).isEmpty();
        assertThat(result.getConflicts()).isEmpty();
        var entity = captureSaved();
        assertThat(entity.getEventId()).isEqualTo(eventId);
        assertThat(entity.getChangeLogEntryId()).isEqualTo(DeviceAuditEventIds.changeLogEntryId(serviceInstanceId, eventId));
        assertThat(entity.getServiceInstanceId()).isEqualTo(serviceInstanceId);
        assertThat(entity.getReceivedAt()).isEqualTo(NOW);
        assertThat(entity.getOccurredAt()).isEqualTo(OCCURRED_AT);
        assertThat(entity.getSubmittedBy()).isEqualTo(SUBJECT);
        assertThat(entity.getChangeLogStatus()).isEqualTo(RECORDED);

        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLogService).append(eq(serviceInstanceId), entry.capture());
        assertThat(entry.getValue().getEntryId()).isEqualTo(entity.getChangeLogEntryId());
        assertThat(entry.getValue().getActor().getType()).isEqualTo(ChangeLogActorType.DEVICE);
        assertThat(entry.getValue().getActor().getSubject()).isEqualTo(SUBJECT);
        assertThat(entry.getValue().getDetails())
                .containsEntry("deviceEventId", eventId.toString())
                .containsEntry("origin", "DEVICE_REPORT")
                .containsEntry("submittedBy", SUBJECT);
    }

    private DeviceAuditEventEntity stored(UUID eventId, DeviceAuditEventChangeLogStatus status) {
        var event = event(eventId);
        var hash = handler.contentHash(new DeviceAuditEventValidator(properties, Clock.fixed(NOW, ZoneOffset.UTC))
                .validate(List.of(event)).get(0));
        var entity = new DeviceAuditEventEntity(serviceInstanceId, eventId);
        entity.setOccurredAt(OCCURRED_AT);
        entity.setReceivedAt(NOW.minusSeconds(60));
        entity.setSubmittedBy(SUBJECT);
        entity.setSource("edge-guard@host-1");
        entity.setAction("LOCAL_CHANGE_APPLIED");
        entity.setDetails("{\"reason\":\"offline\"}");
        entity.setContentHash(hash);
        entity.setChangeLogStatus(status);
        return entity;
    }

    @Test
    void storedEventWithSameContentIsADuplicate() throws Exception {
        var eventId = UUID.randomUUID();
        var stored = stored(eventId, RECORDED);
        when(repository.findById(stored.getChangeLogEntryId())).thenReturn(Optional.of(stored));

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getDuplicates()).containsExactly(eventId);
        assertThat(result.getConflicts()).isEmpty();
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(changeLogService);
    }

    @Test
    void storedEventWithOtherContentIsAConflict() throws Exception {
        var eventId = UUID.randomUUID();
        var stored = stored(eventId, RECORDED);
        when(repository.findById(stored.getChangeLogEntryId())).thenReturn(Optional.of(stored));
        var resent = event(eventId);
        resent.setSummary("changed on the device");

        var result = handler.ingest(serviceInstanceId, List.of(resent), token);

        assertThat(result.getConflicts()).containsExactly(eventId);
        assertThat(result.getDuplicates()).isEmpty();
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void sameEventIdOfAnotherInstanceIsANewEvent() throws Exception {
        var eventId = UUID.randomUUID();
        // Stored for another instance: its row has another key, the lookup for this instance finds nothing
        var other = new DeviceAuditEventEntity(UUID.randomUUID(), eventId);
        when(repository.findById(other.getChangeLogEntryId())).thenReturn(Optional.of(other));

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getAccepted()).containsExactly(eventId);
        assertThat(captureSaved().getChangeLogEntryId()).isNotEqualTo(other.getChangeLogEntryId());
    }

    @Test
    void sameEventIdTwiceInOneBatch() throws Exception {
        var eventId = UUID.randomUUID();
        var changed = event(eventId);
        changed.setSummary("other");

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId), event(eventId), changed), token);

        assertThat(result.getAccepted()).containsExactly(eventId);
        assertThat(result.getDuplicates()).containsExactly(eventId);
        assertThat(result.getConflicts()).containsExactly(eventId);
        verify(repository, times(1)).saveAndFlush(any());
    }

    @Test
    void concurrentlyStoredEventIsADuplicateOrConflict() throws Exception {
        var eventId = UUID.randomUUID();
        var stored = stored(eventId, RECORDED);
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));
        when(repository.findById(stored.getChangeLogEntryId()))
                .thenReturn(Optional.empty())          // classification
                .thenReturn(Optional.of(stored));      // after the failed insert

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getAccepted()).isEmpty();
        assertThat(result.getDuplicates()).containsExactly(eventId);
        verifyNoInteractions(changeLogService);
    }

    @Test
    void concurrentlyStoredEventWithOtherContentIsAConflict() throws Exception {
        var eventId = UUID.randomUUID();
        var stored = stored(eventId, RECORDED);
        stored.setContentHash("f".repeat(64));
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));
        when(repository.findById(stored.getChangeLogEntryId()))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(stored));

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getAccepted()).isEmpty();
        assertThat(result.getConflicts()).containsExactly(eventId);
    }

    @Test
    void failedInsertWithoutAStoredRowIsAnErrorNotADuplicate() {
        // e.g. a value too long for its column: no other request stored the event, so it is lost unless resent
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("Data too long"));
        when(repository.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), token))
                .isInstanceOf(DeviceAuditEventStorageException.class)
                .hasMessageContaining("resend");
        verifyNoInteractions(changeLogService);
    }

    @Test
    void permanentlyFailingEventIsDeadLetteredAndDoesNotBlockNewerOnes() {
        properties.setChangeLogMaxAttempts(3);
        var failing = stored(UUID.randomUUID(), PENDING);
        failing.setChangeLogAttempts(1);
        var newer = stored(UUID.randomUUID(), PENDING);
        org.mockito.Mockito.doAnswer(i -> {
            ChangeLogEntry entry = i.getArgument(1);
            if (entry.getEntryId().equals(failing.getChangeLogEntryId())) {
                throw new IllegalStateException("entry cannot be mapped");
            }
            return new ChangeLogEntryResult(entry.getEntryId(), false, 1L);
        }).when(changeLogService).append(any(), any());
        when(repository.findRetryable(eq(PENDING), eq(3), eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(failing, newer))
                .thenReturn(List.of(failing));

        assertThat(handler.appendPendingToChangeLog()).isEqualTo(2);

        assertThat(newer.getChangeLogStatus()).isEqualTo(RECORDED);
        assertThat(failing.getChangeLogStatus()).isEqualTo(PENDING);
        assertThat(failing.getChangeLogAttempts()).isEqualTo(2);
        assertThat(failing.getChangeLogNextAttemptAt()).isEqualTo(NOW.plus(java.time.Duration.ofMinutes(10)));

        assertThat(handler.appendPendingToChangeLog()).isEqualTo(1);

        assertThat(failing.getChangeLogStatus()).isEqualTo(FAILED);
        assertThat(failing.getChangeLogAttempts()).isEqualTo(3);
        assertThat(failing.getChangeLogNextAttemptAt()).isNull();
        assertThat(failing.getChangeLogLastError()).contains("entry cannot be mapped");
        assertThat(handler.toStoredEvent(failing, null).getChangeLogStatus()).isEqualTo(FAILED);
        assertThat(handler.toStoredEvent(failing, null).getChangeLogAttempts()).isEqualTo(3);
    }

    @Test
    void resendOfADeadLetteredEventIsADuplicateWithoutRetry() throws Exception {
        var eventId = UUID.randomUUID();
        var stored = stored(eventId, FAILED);
        stored.setChangeLogAttempts(10);
        when(repository.findById(stored.getChangeLogEntryId())).thenReturn(Optional.of(stored));

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId)), token);

        assertThat(result.getDuplicates()).containsExactly(eventId);
        verifyNoInteractions(changeLogService);
    }

    @Test
    void backoffDoublesPerAttemptUpToTheMaximum() {
        assertThat(handler.backoff(1)).isEqualTo(java.time.Duration.ofMinutes(5));
        assertThat(handler.backoff(2)).isEqualTo(java.time.Duration.ofMinutes(10));
        assertThat(handler.backoff(4)).isEqualTo(java.time.Duration.ofMinutes(40));
        assertThat(handler.backoff(9)).isEqualTo(java.time.Duration.ofHours(6));
        assertThat(handler.backoff(1000)).isEqualTo(java.time.Duration.ofHours(6));
    }

    @Test
    void lengthLimitsBeyondTheColumnWidthsFailTheStart() {
        new DeviceAuditEventProperties().afterPropertiesSet();

        var tooLong = new DeviceAuditEventProperties();
        tooLong.setMaxFieldLength(256);
        assertThatThrownBy(tooLong::afterPropertiesSet).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("max-field-length");
        var action = new DeviceAuditEventProperties();
        action.setMaxActionLength(1000);
        assertThatThrownBy(action::afterPropertiesSet).hasMessageContaining("max-action-length");
        var summary = new DeviceAuditEventProperties();
        summary.setMaxSummaryLength(20_000);
        assertThatThrownBy(summary::afterPropertiesSet).hasMessageContaining("max-summary-length");
        var attempts = new DeviceAuditEventProperties();
        attempts.setChangeLogMaxAttempts(0);
        assertThatThrownBy(attempts::afterPropertiesSet).hasMessageContaining("change-log-max-attempts");
    }

    @Test
    void clientOfAnotherInstanceIsForbiddenAndNothingIsStored() {
        var otherInstancesClient = serviceAccountToken(
                ServiceInstanceClientCredentialsIssuer.clientId(UUID.randomUUID()), List.of());

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), otherInstancesClient))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("slm-service-" + serviceInstanceId)
                .hasMessageContaining("azp");
        // checked before the existence: a foreign client learns nothing about the instance
        verifyNoInteractions(repository, changeLogService, provenanceAccess, serviceInstancePersistence);
    }

    @Test
    void ownerWithTheDeviceRoleButAnotherClientIsForbidden() {
        // a person (or a device account) in the owner group with slm-device, token of another client: no longer enough
        var ownerWithDeviceRole = serviceAccountToken("ui", SUBJECT, List.of(OWNER_GROUP));

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), ownerWithDeviceRole))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(repository, changeLogService);
    }

    @Test
    void tokenWithoutAzpIsForbidden() {
        var withoutAzp = new JwtAuthenticationToken(Jwt.withTokenValue("t").header("alg", "none").subject(SUBJECT)
                .claim("groups", List.of(OWNER_GROUP)).build(),
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_slm-device")));

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), withoutAzp))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void ownClientWithoutTheDeviceRoleIsForbidden() {
        var ownClientWithoutRole = new JwtAuthenticationToken(Jwt.withTokenValue("t").header("alg", "none")
                .subject(SUBJECT).claim("azp", ServiceInstanceClientCredentialsIssuer.clientId(serviceInstanceId)).build(),
                List.of());

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), ownClientWithoutRole))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("slm-device");
        verifyNoInteractions(repository, changeLogService);
    }

    @Test
    void ownClientNeedsNoGroupsAndNoInstanceAccessCheck() throws Exception {
        var eventId = UUID.randomUUID();

        assertThat(handler.ingest(serviceInstanceId, List.of(event(eventId)), token).getAccepted()).containsExactly(eventId);
        verify(provenanceAccess, never()).canAccess(any(), any());
        verify(serviceInstancePersistence, never()).getById(any(), any(UserContext.class));
    }

    @Test
    void ownClientOfAnUnknownInstanceGetsNotFound() {
        var unknownInstance = UUID.randomUUID();
        var clientOfUnknown = serviceAccountToken(ServiceInstanceClientCredentialsIssuer.clientId(unknownInstance), List.of());

        assertThatThrownBy(() -> handler.ingest(unknownInstance, List.of(event(UUID.randomUUID())), clientOfUnknown))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
        assertThatThrownBy(() -> handler.getEvents(unknownInstance, null, null, null, 0, 10, clientOfUnknown))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
        verifyNoInteractions(repository, changeLogService);
    }

    @Test
    void reportingWithoutTheDeviceRoleIsDeniedEvenForTheOwnerGroup() {
        var ownerWithoutRole = userTokenWithoutDeviceRole(List.of(OWNER_GROUP));

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), ownerWithoutRole))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("slm-device");
        verifyNoInteractions(repository, changeLogService, provenanceAccess, serviceInstancePersistence);
    }

    @Test
    void readingNeedsNoDeviceRole() throws Exception {
        var ownerWithoutRole = userTokenWithoutDeviceRole(List.of(OWNER_GROUP));
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenAnswer(i -> new PageImpl<>(List.of(), (Pageable) i.getArgument(1), 0));

        assertThat(handler.getEvents(serviceInstanceId, null, null, null, 0, 10, ownerWithoutRole).getTotalElements())
                .isZero();
    }

    @Test
    void ownClientReadsItsEventsWithoutGroups() throws Exception {
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenAnswer(i -> new PageImpl<>(List.of(), (Pageable) i.getArgument(1), 0));

        assertThat(handler.getEvents(serviceInstanceId, null, null, null, 0, 10, token).getTotalElements()).isZero();
        verify(provenanceAccess, never()).canAccess(any(), any());
    }

    @Test
    void clientOfAnotherInstanceCannotReadTheEvents() {
        var otherInstancesClient = serviceAccountToken(
                ServiceInstanceClientCredentialsIssuer.clientId(UUID.randomUUID()), List.of("/users/someone-else"));

        assertThatThrownBy(() -> handler.getEvents(serviceInstanceId, null, null, null, 0, 10, otherInstancesClient))
                .isInstanceOf(ServiceInstanceNotFoundException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void batchLargerThanTheRateLimitIsTooLargeNotRateLimited() {
        properties.setRateLimitPerMinute(2);

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId,
                List.of(event(UUID.randomUUID()), event(UUID.randomUUID()), event(UUID.randomUUID())), token))
                .isInstanceOf(DeviceAuditEventBatchTooLargeException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void defaultsBoundWhatADeviceCanAddToTheChangeLog() {
        var defaults = new DeviceAuditEventProperties();
        assertThat(defaults.getMaxEventsPerInstance()).isEqualTo(5_000);
        assertThat(defaults.getRateLimitPerMinute()).isEqualTo(60);
        assertThat(defaults.getMaxBatchSize()).isLessThanOrEqualTo(defaults.getRateLimitPerMinute());
        assertThat(defaults.getMaxFieldLength()).isLessThanOrEqualTo(255);
    }

    @Test
    void undeployedInstanceIsKnownViaTheProvenance() throws Exception {
        // The live instance is gone, the provenance still knows it (its client is deleted with the instance, a token
        // issued before stays valid until it expires)
        var eventId = UUID.randomUUID();

        var result = handler.ingest(serviceInstanceId, List.of(eventWithoutReview(eventId)), token);

        assertThat(result.getAccepted()).containsExactly(eventId);
        verify(provenanceAccess).exists(serviceInstanceId);
        verify(serviceInstancePersistence, never()).getByIdUnfiltered(any());
    }

    @Test
    void instanceUnknownToTheProvenanceIsLookedUpLive() throws Exception {
        when(provenanceAccess.exists(serviceInstanceId)).thenReturn(false);
        when(serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId)).thenReturn(Optional.of(mock(ServiceInstance.class)));

        assertThat(handler.ingest(serviceInstanceId, List.of(eventWithoutReview(UUID.randomUUID())), token).getAccepted()).hasSize(1);
        verify(serviceInstancePersistence).getByIdUnfiltered(serviceInstanceId);
    }

    @Test
    void instanceOwnersStillReadViaTheProvenanceAfterTheUndeployment() throws Exception {
        when(serviceInstancePersistence.getById(eq(serviceInstanceId), any(UserContext.class))).thenReturn(Optional.empty());
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenAnswer(i -> new PageImpl<>(List.of(), (Pageable) i.getArgument(1), 0));

        assertThat(handler.getEvents(serviceInstanceId, null, null, null, 0, 10,
                userTokenWithoutDeviceRole(List.of(OWNER_GROUP))).getTotalElements()).isZero();
        verify(provenanceAccess).canAccess(eq(serviceInstanceId), any(Principal.class));
    }

    @Test
    void invalidBatchStoresNothing() {
        var reserved = event(UUID.randomUUID());
        reserved.setAction("UNDEPLOY");

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID()), reserved), token))
                .isInstanceOf(DeviceAuditEventValidationException.class);
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(changeLogService);
    }

    @Test
    void referencesAreStoredAndMappedByIdOnly() throws Exception {
        var orderId = UUID.randomUUID();
        var changeRequestId = UUID.randomUUID();
        var jobId = UUID.randomUUID();
        var order = new ServiceOrder(orderId);
        order.setServiceInstanceId(serviceInstanceId);
        when(serviceOrderRepository.findById(orderId)).thenReturn(Optional.of(order));
        var event = event(UUID.randomUUID());
        event.setOrderId(orderId.toString());
        event.setChangeRequestId(changeRequestId.toString());
        event.setJobId(jobId.toString());

        handler.ingest(serviceInstanceId, List.of(event), token);

        var entity = captureSaved();
        assertThat(entity.getOrderId()).isEqualTo(orderId);
        assertThat(entity.getChangeRequestId()).isEqualTo(changeRequestId);
        assertThat(entity.getJobId()).isEqualTo(jobId);
        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLogService).append(eq(serviceInstanceId), entry.capture());
        assertThat(entry.getValue().getOrderId()).isEqualTo(orderId);
        assertThat(entry.getValue().getRequestRef()).isNull();
        assertThat(entry.getValue().getChangeRequestId()).isEqualTo(changeRequestId);
        assertThat(entry.getValue().getJobId()).isEqualTo(jobId.toString());
        assertThat(entry.getValue().getDetails()).doesNotContainKeys("orderId", "changeRequestId", "jobId");
        assertThat(handler.toStoredEvent(entity, null).getOrderId()).isEqualTo(orderId);
    }

    @Test
    void orderOfAnotherInstanceIsRejectedUnknownOrderIsAccepted() throws Exception {
        var foreignOrderId = UUID.randomUUID();
        var foreignOrder = new ServiceOrder(foreignOrderId);
        foreignOrder.setServiceInstanceId(UUID.randomUUID());
        when(serviceOrderRepository.findById(foreignOrderId)).thenReturn(Optional.of(foreignOrder));
        var foreign = event(UUID.randomUUID());
        foreign.setOrderId(foreignOrderId.toString());
        var unknown = event(UUID.randomUUID());
        unknown.setOrderId(UUID.randomUUID().toString());

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(unknown, foreign), token))
                .isInstanceOfSatisfying(DeviceAuditEventValidationException.class, e -> assertThat(e.getErrors())
                        .singleElement().satisfies(error -> {
                            assertThat(error.getIndex()).isEqualTo(1);
                            assertThat(error.getField()).isEqualTo("orderId");
                        }));
        verify(repository, never()).saveAndFlush(any());

        assertThat(handler.ingest(serviceInstanceId, List.of(unknown), token).getAccepted()).hasSize(1);
    }

    @Test
    void storageLimitRejectsTheBatchBeforeStoring() {
        properties.setMaxEventsPerInstance(10);
        when(repository.countByServiceInstanceId(serviceInstanceId)).thenReturn(9L);

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId,
                List.of(event(UUID.randomUUID()), event(UUID.randomUUID())), token))
                .isInstanceOf(DeviceAuditEventStorageLimitException.class)
                .hasMessageContaining("10");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void rateLimitPerInstanceAndMinute() throws Exception {
        properties.setRateLimitPerMinute(3);
        handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID()), event(UUID.randomUUID())), token);

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId,
                List.of(event(UUID.randomUUID()), event(UUID.randomUUID())), token))
                .isInstanceOfSatisfying(DeviceAuditEventRateLimitException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isBetween(1L, 60L));
        // Fits into the rest of the minute; another instance has its own limit
        handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), token);
    }

    private static org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent eventWithoutReview(UUID eventId) {
        var event = event(eventId);
        event.setAction("LOCAL_ROLLBACK");
        return event;
    }

    private ServiceInstance liveInstance(UUID resourceId) {
        var instance = mock(ServiceInstance.class);
        when(instance.getResourceId()).thenReturn(resourceId);
        when(serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId)).thenReturn(Optional.of(instance));
        when(serviceInstancePersistence.getOwnerGroups(serviceInstanceId)).thenReturn(java.util.Set.of(OWNER_GROUP));
        return instance;
    }

    private org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent appliedChange(UUID eventId) {
        var event = event(eventId);
        event.setAction("LOCAL_CHANGE_APPLIED");
        event.setActor("agent:tuner");
        event.setDetails(Map.of("changes", Map.of("speed", 60), "reason", "too slow",
                "reviewDueAt", "2026-12-20T00:00:00Z"));
        return event;
    }

    @Test
    void appliedLocalChangeIsRecordedForReviewWithTheIdOfTheEvent() throws Exception {
        var resourceId = UUID.randomUUID();
        liveInstance(resourceId);
        var eventId = UUID.randomUUID();

        handler.ingest(serviceInstanceId, List.of(appliedChange(eventId)), token);

        var recorded = ArgumentCaptor.forClass(DeviceChangeRequests.DeviceChange.class);
        verify(deviceChangeRequests).recordApplied(recorded.capture());
        var change = recorded.getValue();
        assertThat(change.changeRequestId()).isEqualTo(DeviceAuditEventIds.changeLogEntryId(serviceInstanceId, eventId));
        assertThat(change.resourceId()).isEqualTo(resourceId);
        assertThat(change.serviceInstanceId()).isEqualTo(serviceInstanceId);
        assertThat(change.deviceSubject()).isEqualTo(SUBJECT);
        assertThat(change.reportedAgent()).isEqualTo("agent:tuner");
        assertThat(change.changes()).containsExactly(new Change("speed", null, "60"));
        assertThat(change.description()).isEqualTo("too slow");
        assertThat(change.reviewDueAt()).isEqualTo(Instant.parse("2026-12-20T00:00:00Z"));
        assertThat(change.ownerGroups()).containsExactly(OWNER_GROUP);
        assertThat(captureSaved().getChangeRequestToRecord()).isFalse();
    }

    private org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent eventOf(String action, UUID changeRequestId) {
        var event = event(UUID.randomUUID());
        event.setAction(action);
        event.setChangeRequestId(changeRequestId == null ? null : changeRequestId.toString());
        event.setDetails(Map.of("changes", Map.of("speed", 60), "riskClass", 1,
                "reasons", List.of("autonomy level PROPOSE_ONLY")));
        return event;
    }

    @Test
    void oldValueAndTitleComeFromTheDeviceAndSecretsAreMasked() throws Exception {
        liveInstance(UUID.randomUUID());
        var event = eventOf("ESCALATED", null);
        event.setSummary("change 1 escalated to the SLM change request flow");
        event.setDetails(Map.of("changes", Map.of("speed", 70, "db.password", "new"),
                "previous", Map.of("speed", 60, "db.password", "old"), "riskClass", 1));

        handler.ingest(serviceInstanceId, List.of(event), token);

        var proposed = ArgumentCaptor.forClass(DeviceChangeRequests.DeviceChange.class);
        verify(deviceChangeRequests).propose(proposed.capture());
        var change = proposed.getValue();
        assertThat(change.changes()).containsExactlyInAnyOrder(new Change("speed", "60", "70"),
                new Change("db.password", "******", "new"));   // the new value stays: approval and result are bound to it
        assertThat(change.changes()).allMatch(c -> c.recordedBy() == RecordedBy.REQUESTER);
        assertThat(change.title()).contains("speed: 60 -> 70").doesNotContain("escalated", "old", "new").contains("db.password: ****** -> ******");
    }

    @Test
    void onlyRealSecretKeysAreMasked() {
        for (var secret : List.of("db.password", "passwd", "apiKey", "api_key", "ssh-key", "client_secret", "token",
                "auth.token", "accessToken", "key", "tls.key", "credentials")) {
            assertThat(DeviceEventChangeRequests.secret(secret)).as(secret).isTrue();
        }
        for (var plain : List.of("speed", "bypass", "passive", "pass_count", "max_tokens", "monkey", "keyboard",
                "motion.speed", "tokens")) {
            assertThat(DeviceEventChangeRequests.secret(plain)).as(plain).isFalse();
        }
    }

    @Test
    void longOldValueAndTitleAreBoundedAndControlCharactersRemoved() {
        var longValue = "x".repeat(5000);
        var title = DeviceEventChangeRequests.title(false, List.of(
                new Change("a", longValue, "line\nbreak"), new Change("b", longValue, longValue)), null);
        assertThat(title.length()).isLessThanOrEqualTo(DeviceEventChangeRequests.MAX_TITLE_LENGTH);
        assertThat(title).doesNotContain("\n").startsWith("Change proposed by the device: a: ");
    }

    @Test
    void oldGuardWithoutPreviousStillGivesAChange() throws Exception {
        liveInstance(UUID.randomUUID());
        handler.ingest(serviceInstanceId, List.of(eventOf("ESCALATED", null)), token);
        var proposed = ArgumentCaptor.forClass(DeviceChangeRequests.DeviceChange.class);
        verify(deviceChangeRequests).propose(proposed.capture());
        assertThat(proposed.getValue().changes()).containsExactly(new Change("speed", null, "60"));
        assertThat(proposed.getValue().title()).isEqualTo("Change proposed by the device: speed: 60");
    }

    @Test
    void escalatedChangeIsProposed() throws Exception {
        liveInstance(UUID.randomUUID());

        handler.ingest(serviceInstanceId, List.of(eventOf("ESCALATED", null)), token);

        var proposed = ArgumentCaptor.forClass(DeviceChangeRequests.DeviceChange.class);
        verify(deviceChangeRequests).propose(proposed.capture());
        verify(deviceChangeRequests, never()).recordApplied(any());
        assertThat(proposed.getValue().changes()).containsExactly(new Change("speed", null, "60"));
        assertThat(proposed.getValue().riskClass()).isEqualTo(1);
        assertThat(proposed.getValue().reasons()).containsExactly("autonomy level PROPOSE_ONLY");
    }

    @Test
    void escalationWithoutChangesIsNotProposed() throws Exception {
        liveInstance(UUID.randomUUID());
        var event = eventOf("ESCALATED", null);
        event.setDetails(Map.of("_truncated", List.of("changes")));
        handler.ingest(serviceInstanceId, List.of(event), token);
        verifyNoInteractions(deviceChangeRequests);
    }

    @Test
    void resultOfAnApprovedChangeCompletesItsChangeRequest() throws Exception {
        liveInstance(UUID.randomUUID());
        var approved = UUID.randomUUID();
        when(deviceChangeRequests.complete(any(), any(), any(), any(), anyBoolean(), any())).thenReturn(true);

        handler.ingest(serviceInstanceId, List.of(eventOf("LOCAL_CHANGE_APPLIED", approved)), token);
        handler.ingest(serviceInstanceId, List.of(eventOf("LOCAL_ROLLBACK", approved)), token);

        verify(deviceChangeRequests).complete(eq(approved), eq(serviceInstanceId), any(),
                eq(List.of(new Change("speed", null, "60"))), eq(true), any());
        verify(deviceChangeRequests).complete(eq(approved), eq(serviceInstanceId), any(), isNull(), eq(false), any());
        verify(deviceChangeRequests, never()).recordApplied(any());
    }

    @Test
    void appliedChangeWithoutMatchingApprovalIsReviewed() throws Exception {
        liveInstance(UUID.randomUUID());
        when(deviceChangeRequests.complete(any(), any(), any(), any(), anyBoolean(), any())).thenReturn(false);

        handler.ingest(serviceInstanceId, List.of(eventOf("LOCAL_CHANGE_APPLIED", UUID.randomUUID())), token);

        verify(deviceChangeRequests).recordApplied(any());
    }

    @Test
    void otherEventsAreNotRecordedForReview() throws Exception {
        liveInstance(UUID.randomUUID());
        var event = event(UUID.randomUUID());
        event.setAction("CHANGE_BLOCKED");

        handler.ingest(serviceInstanceId, List.of(event), token);

        verifyNoInteractions(deviceChangeRequests);
        assertThat(captureSaved().getChangeRequestToRecord()).isFalse();
    }

    @Test
    void failedRecordingDoesNotFailTheRequestAndIsRetried() throws Exception {
        liveInstance(UUID.randomUUID());
        doThrow(new IllegalStateException("database not reachable")).when(deviceChangeRequests).recordApplied(any());

        var result = handler.ingest(serviceInstanceId, List.of(appliedChange(UUID.randomUUID())), token);

        assertThat(result.getAccepted()).hasSize(1);
        var stored = captureSaved();
        assertThat(stored.getChangeRequestToRecord()).isTrue();

        reset(deviceChangeRequests);
        when(repository.findByChangeRequestToRecordTrueOrderByReceivedAtDesc(any())).thenReturn(List.of(stored));
        assertThat(handler.recordPendingChangeRequests()).isEqualTo(1);
        verify(deviceChangeRequests).recordApplied(any());
        assertThat(stored.getChangeRequestToRecord()).isFalse();
    }

    @Test
    void nothingIsLeftToReviewAfterTheUndeployment() throws Exception {
        when(serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId)).thenReturn(Optional.empty());

        handler.ingest(serviceInstanceId, List.of(appliedChange(UUID.randomUUID())), token);

        verify(deviceChangeRequests, never()).recordApplied(any());
        assertThat(captureSaved().getChangeRequestToRecord()).isFalse();
    }

    @Test
    void deviceReadsTheReviewWithItsEvent() throws Exception {
        var event = stored(UUID.randomUUID(), RECORDED);
        var dueAt = Instant.parse("2026-12-20T00:00:00Z");
        when(repository.findAll(any(org.springframework.data.jpa.domain.Specification.class), any(Pageable.class)))
                .thenAnswer(i -> new org.springframework.data.domain.PageImpl<>(List.of(event), i.getArgument(1), 1));
        when(deviceChangeRequests.findStatus(List.of(event.getChangeLogEntryId()))).thenReturn(Map.of(
                event.getChangeLogEntryId(), new DeviceChangeRequests.Status(ChangeRequestState.SUCCEEDED, ReviewStatus.CONFIRMED, dueAt)));

        var review = handler.getEvents(serviceInstanceId, null, null, null, 0, 10, token).getItems().get(0).getChangeRequest();

        assertThat(review.getId()).isEqualTo(event.getChangeLogEntryId());
        assertThat(review.getReviewStatus()).isEqualTo("CONFIRMED");
        assertThat(review.getState()).isEqualTo("SUCCEEDED");
        assertThat(review.getReviewDueAt()).isEqualTo(dueAt);
    }

    @Test
    void invalidBatchesCountAgainstTheRateLimit() {
        properties.setRateLimitPerMinute(1);
        var invalid = event(UUID.randomUUID());
        invalid.setAction(null);

        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(invalid), token))
                .isInstanceOf(DeviceAuditEventValidationException.class);
        assertThatThrownBy(() -> handler.ingest(serviceInstanceId, List.of(invalid), token))
                .isInstanceOf(DeviceAuditEventRateLimitException.class);
    }

    @Test
    void eventIsStoredWithoutChangeLogService() throws Exception {
        when(changeLogServiceProvider.getIfAvailable()).thenReturn(null);

        var result = handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), token);

        assertThat(result.getAccepted()).hasSize(1);
        assertThat(captureSaved().getChangeLogStatus()).isEqualTo(PENDING);
        assertThat(handler.appendPendingToChangeLog()).isZero();
    }

    @Test
    void failedAppendStaysPendingAndIsRetriedWithTheIdenticalEntry() throws Exception {
        var eventId = UUID.randomUUID();
        doThrow(new IllegalStateException("database not reachable")).when(changeLogService).append(any(), any());

        var result = handler.ingest(serviceInstanceId, List.of(eventWithoutReview(eventId)), token);

        assertThat(result.getAccepted()).containsExactly(eventId);
        var stored = captureSaved();
        assertThat(stored.getChangeLogStatus()).isEqualTo(PENDING);
        var firstEntry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLogService).append(eq(serviceInstanceId), firstEntry.capture());

        // Scheduled retry
        reset(changeLogService);
        when(changeLogService.append(any(), any())).thenReturn(new ChangeLogEntryResult(eventId, false, 1L));
        assertThat(stored.getChangeLogAttempts()).isEqualTo(1);
        assertThat(stored.getChangeLogNextAttemptAt()).isEqualTo(NOW.plus(java.time.Duration.ofMinutes(5)));
        assertThat(stored.getChangeLogLastError()).contains("database not reachable");
        when(repository.findRetryable(eq(PENDING), eq(10), eq(NOW), any(Pageable.class))).thenReturn(List.of(stored));

        assertThat(handler.appendPendingToChangeLog()).isEqualTo(1);

        var retryEntry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLogService).append(eq(serviceInstanceId), retryEntry.capture());
        assertThat(retryEntry.getValue()).isEqualTo(firstEntry.getValue());
        assertThat(stored.getChangeLogStatus()).isEqualTo(RECORDED);
        assertThat(stored.getChangeLogAttempts()).isEqualTo(2);
        // once for the failed attempt (backoff), once for RECORDED
        verify(repository, times(2)).save(stored);
    }

    @Test
    void resendOfAPendingEventRetriesWithTheStoredContent() throws Exception {
        var eventId = UUID.randomUUID();
        var stored = stored(eventId, PENDING);
        when(repository.findById(stored.getChangeLogEntryId())).thenReturn(Optional.of(stored));
        var resent = event(eventId);
        resent.setDetails(Map.of("reason", "changed on the device"));

        var result = handler.ingest(serviceInstanceId, List.of(resent), token);

        assertThat(result.getConflicts()).containsExactly(eventId);
        var entry = ArgumentCaptor.forClass(ChangeLogEntry.class);
        verify(changeLogService).append(eq(serviceInstanceId), entry.capture());
        assertThat(entry.getValue().getDetails()).containsEntry("reason", "offline");
        assertThat(stored.getChangeLogStatus()).isEqualTo(RECORDED);
    }

    @Test
    void changeLogConflictKeepsTheEventAndIsNotRetried() throws Exception {
        var eventId = UUID.randomUUID();
        doThrow(new ChangeLogConflictException(eventId)).when(changeLogService).append(any(), any());

        var result = handler.ingest(serviceInstanceId, List.of(event(eventId), event(UUID.randomUUID())), token);

        assertThat(result.getAccepted()).hasSize(2);
        var saved = ArgumentCaptor.forClass(DeviceAuditEventEntity.class);
        verify(repository, times(2)).saveAndFlush(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(e -> assertThat(e.getChangeLogStatus()).isEqualTo(CONFLICT));
    }

    @Test
    void reservedActionRefusedByTheChangeLogIsMarkedRejected() throws Exception {
        doThrow(new ChangeLogReservedActionException("NEW_RESERVED")).when(changeLogService).append(any(), any());

        handler.ingest(serviceInstanceId, List.of(event(UUID.randomUUID())), token);

        assertThat(captureSaved().getChangeLogStatus()).isEqualTo(REJECTED);
    }

    @Test
    void getEventsCapsThePageSizeAndMapsStoredEvents() throws Exception {
        properties.setMaxPageSize(50);
        var eventId = UUID.randomUUID();
        var entity = stored(eventId, RECORDED);
        entity.setAdditionalFields("{\"sequence\":42}");
        var pageable = ArgumentCaptor.forClass(Pageable.class);
        when(repository.findAll(any(Specification.class), pageable.capture()))
                .thenAnswer(i -> new PageImpl<>(List.of(entity), (Pageable) i.getArgument(1), 1));

        var page = handler.getEvents(serviceInstanceId, "LOCAL_CHANGE_APPLIED", null, null, 0, 1000, token);

        assertThat(pageable.getValue().getPageSize()).isEqualTo(50);
        assertThat(page.getTotalElements()).isEqualTo(1);
        var item = page.getItems().get(0);
        assertThat(item.getEventId()).isEqualTo(eventId);
        assertThat(item.getChangeLogEntryId()).isEqualTo(entity.getChangeLogEntryId());
        assertThat(item.getDetails()).containsEntry("reason", "offline");
        assertThat(item.getAdditionalFields()).containsEntry("sequence", 42);
        assertThat(item.getChangeLogStatus()).isEqualTo(RECORDED);
        verifyNoInteractions(changeLogService);
    }

    @Test
    void submittedByIsTheSubjectNotTheUsername() {
        assertThat(DeviceAuditEventHandler.submittedBy(token)).isEqualTo(SUBJECT);

        var withoutSubject = new JwtAuthenticationToken(Jwt.withTokenValue("t").header("alg", "none")
                .claim("azp", "edge-guard").claim("preferred_username", "jane.doe").build(), List.of(), "jane.doe");
        assertThat(DeviceAuditEventHandler.submittedBy(withoutSubject)).isEqualTo("edge-guard");
    }
}
