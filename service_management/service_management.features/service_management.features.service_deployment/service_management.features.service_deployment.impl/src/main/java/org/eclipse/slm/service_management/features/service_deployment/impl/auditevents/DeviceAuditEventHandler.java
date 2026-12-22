package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventError;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventValidationException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventIngestResult;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventPage;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventStorageException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventStorageLimitException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventsRestApiConfig;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.StoredDeviceAuditEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceChangeRequestStatus;
import org.eclipse.slm.service_management.features.change_requests.api.DeviceIdentity;
import org.eclipse.slm.service_management.features.change_requests.api.spi.DeviceChangeRequests;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.InstanceProvenanceAccess;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceInstanceClientCredentialsIssuer;
import org.eclipse.slm.service_management.features.service_deployment.impl.deployment.ServiceOrderJpaRepository;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogConflictException;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogReservedActionException;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Stores audit events that devices report late (store-and-forward) and appends them to the change log (provenance)
 * of the service instance.
 *
 * <ul>
 *     <li>Reporting is bound to the service instance: the token must have the realm role
 *     {@value DeviceAuditEventsRestApiConfig#DEVICE_ROLE} and come from the instance's own Keycloak client (claim
 *     {@code azp} = {@code slm-service-<serviceInstanceId>}, see {@link ServiceInstanceClientCredentialsIssuer}),
 *     otherwise HTTP 403. Group membership plays no role: no owner group, no {@code groups} claim, and no other
 *     identity (owner, admin) may report for the instance. An instance that does not exist (neither live nor in the
 *     provenance) is reported as not found, after the client check.</li>
 *     <li>Reading: callers with access to the instance via {@link InstanceProvenanceAccess} (owner group snapshot,
 *     also after the undeployment) or the access check of the live instance (for instances the provenance does not
 *     know yet), otherwise not found; and the instance's own client (same binding as for reporting).</li>
 *     <li>Validation: the whole batch is validated before anything is stored ({@link DeviceAuditEventValidator}).
 *     orderId, changeRequestId and jobId are references by id (no content is copied); an orderId of another service
 *     instance is rejected, the other references are only checked for their format.</li>
 *     <li>Limits: size of the request body, before it is parsed (HTTP 413, {@link DeviceAuditEventBodyLimit});
 *     submitted events per minute and service instance, before they are validated (HTTP 429); stored events per
 *     service instance, before anything of the batch is stored (HTTP 507). Stored events are deleted with the
 *     retention of the change log ({@link DeviceAuditEventRetentionJob}).</li>
 *     <li>Idempotency: event ids are unique per service instance. An event id that is already stored is a duplicate
 *     (same content) or a conflict (other content, logged as warning); neither is stored again. A failed insert counts
 *     as duplicate/conflict only if the row exists afterwards (stored concurrently); otherwise the request fails.</li>
 *     <li>Change log: every accepted event is appended to the {@link ChangeLogService}, with an entry built from the
 *     stored event only ({@link DeviceAuditEventChangeLogMapper}), so a retry is identical to the first attempt. If
 *     there is no change log or the append fails (e.g. database or AAS temporarily unavailable), the event stays
 *     {@code PENDING} and is appended by {@link DeviceAuditEventChangeLogRetryJob} (or when the device resends it),
 *     with a backoff between attempts; after {@code change-log-max-attempts} it is {@code FAILED} (dead letter).
 *     A change log conflict or refusal is logged as error and marked {@code CONFLICT} / {@code REJECTED}, not
 *     retried; the request does not fail.</li>
 *     <li>Review: a change the device applied on its own ({@value DeviceEventChangeRequests#ACTION_APPLIED}) becomes a change
 *     request with a pending review, one it asks for ({@value DeviceEventChangeRequests#ACTION_ESCALATED}) a submitted one ({@link DeviceEventChangeRequests}); its state is returned with the event.</li>
 * </ul>
 */
@Component
public class DeviceAuditEventHandler {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceAuditEventHandler.class);

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    private final DeviceAuditEventJpaRepository repository;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final InstanceProvenanceAccess instanceProvenanceAccess;
    private final ServiceOrderJpaRepository serviceOrderRepository;
    private final DeviceAuditEventValidator validator;
    private final DeviceAuditEventProperties properties;
    private final ObjectProvider<ChangeLogService> changeLogServiceProvider;
    private final DeviceEventChangeRequests changeRequests;
    private final Clock clock;
    private final DeviceAuditEventRateLimiter rateLimiter;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final JsonMapper canonicalJsonMapper = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();
    private final AtomicBoolean missingChangeLogServiceLogged = new AtomicBoolean(false);

    @Autowired
    public DeviceAuditEventHandler(DeviceAuditEventJpaRepository repository,
                                   ServiceInstancePersistence serviceInstancePersistence,
                                   InstanceProvenanceAccess instanceProvenanceAccess,
                                   ServiceOrderJpaRepository serviceOrderRepository,
                                   DeviceAuditEventValidator validator,
                                   DeviceAuditEventProperties properties,
                                   ObjectProvider<ChangeLogService> changeLogServiceProvider,
                                   DeviceEventChangeRequests changeRequests) {
        this(repository, serviceInstancePersistence, instanceProvenanceAccess, serviceOrderRepository, validator, properties,
                changeLogServiceProvider, changeRequests, Clock.systemUTC());
    }

    DeviceAuditEventHandler(DeviceAuditEventJpaRepository repository,
                            ServiceInstancePersistence serviceInstancePersistence,
                            InstanceProvenanceAccess instanceProvenanceAccess,
                            ServiceOrderJpaRepository serviceOrderRepository,
                            DeviceAuditEventValidator validator,
                            DeviceAuditEventProperties properties,
                            ObjectProvider<ChangeLogService> changeLogServiceProvider,
                            DeviceEventChangeRequests changeRequests, Clock clock) {
        this.repository = repository;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.instanceProvenanceAccess = instanceProvenanceAccess;
        this.serviceOrderRepository = serviceOrderRepository;
        this.validator = validator;
        this.properties = properties;
        this.changeLogServiceProvider = changeLogServiceProvider;
        this.changeRequests = changeRequests;
        this.clock = clock;
        this.rateLimiter = new DeviceAuditEventRateLimiter(clock);
    }

    private enum Outcome { NEW, DUPLICATE, CONFLICT }

    public DeviceAuditEventIngestResult ingest(UUID serviceInstanceId, List<DeviceAuditEvent> events,
                                               JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException {
        checkDeviceRole(jwtAuthenticationToken);
        checkInstanceClient(serviceInstanceId, jwtAuthenticationToken);
        this.checkExists(serviceInstanceId);
        this.validator.checkBatch(events);
        // Before the validation, so that invalid batches count as well
        this.rateLimiter.acquire(serviceInstanceId, events.size(), this.properties.getRateLimitPerMinute());
        var validatedEvents = this.validator.validate(events);
        this.checkOrderReferences(serviceInstanceId, validatedEvents);

        var submittedBy = submittedBy(jwtAuthenticationToken);
        var receivedAt = Instant.now(this.clock).truncatedTo(ChronoUnit.MILLIS);
        var accepted = new ArrayList<UUID>();
        var duplicates = new ArrayList<UUID>();
        var conflicts = new ArrayList<UUID>();

        // Classify first, so that the storage limit is checked before anything is stored
        var hashesInBatch = new HashMap<UUID, String>();
        var toStore = new ArrayList<DeviceAuditEventEntity>();
        for (var event : validatedEvents) {
            var contentHash = this.contentHash(event);
            var firstInBatch = hashesInBatch.putIfAbsent(event.eventId(), contentHash);
            if (firstInBatch != null) {
                this.collect(firstInBatch.equals(contentHash) ? Outcome.DUPLICATE : Outcome.CONFLICT,
                        event.eventId(), duplicates, conflicts);
                continue;
            }
            var existing = this.repository.findById(DeviceAuditEventIds.changeLogEntryId(serviceInstanceId, event.eventId()));
            if (existing.isPresent()) {
                this.collect(this.handleExisting(event, contentHash, existing.get()), event.eventId(), duplicates, conflicts);
                continue;
            }
            toStore.add(this.toEntity(serviceInstanceId, event, submittedBy, receivedAt, contentHash));
        }

        if (!toStore.isEmpty()) {
            var stored = this.repository.countByServiceInstanceId(serviceInstanceId);
            if (stored + toStore.size() > this.properties.getMaxEventsPerInstance()) {
                throw new DeviceAuditEventStorageLimitException(stored, toStore.size(),
                        this.properties.getMaxEventsPerInstance());
            }
        }

        for (var entity : toStore) {
            try {
                entity = this.repository.saveAndFlush(entity);
            } catch (DataIntegrityViolationException e) {
                // A duplicate only if another request stored the same event id concurrently: re-read after the
                // failed (rolled back) insert. Any other violation must not be reported as success.
                var concurrent = this.repository.findById(entity.getChangeLogEntryId());
                if (concurrent.isEmpty()) {
                    LOG.error("Storing device audit event [eventId='{}'] of service instance [id='{}'] failed: {}",
                            entity.getEventId(), serviceInstanceId, e.getMostSpecificCause().toString());
                    throw new DeviceAuditEventStorageException("Storing audit event " + entity.getEventId()
                            + " failed; events before it in the batch are stored, resend the batch", e);
                }
                var outcome = concurrent.get().getContentHash().equals(entity.getContentHash())
                        ? Outcome.DUPLICATE : Outcome.CONFLICT;
                this.collect(outcome, entity.getEventId(), duplicates, conflicts);
                continue;
            }
            accepted.add(entity.getEventId());
            this.appendToChangeLog(entity);
            this.recordChangeRequest(entity);
        }

        LOG.info("Device audit events for service instance [id='{}'] submitted by '{}': {} accepted, {} duplicates, "
                + "{} conflicts", serviceInstanceId, submittedBy, accepted.size(), duplicates.size(), conflicts.size());
        return new DeviceAuditEventIngestResult(accepted, duplicates, conflicts);
    }

    public DeviceAuditEventPage getEvents(UUID serviceInstanceId, String action, Instant from, Instant to,
                                          int page, int size, JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException {
        if (isInstanceClient(serviceInstanceId, jwtAuthenticationToken)) {
            // The instance's own client reads the events it reported
            this.checkExists(serviceInstanceId);
        } else {
            this.checkAccess(serviceInstanceId, jwtAuthenticationToken);
        }
        var pageNumber = Math.max(page, 0);
        var pageSize = Math.min(Math.max(size, 1), this.properties.getMaxPageSize());
        var sort = Sort.by(Sort.Order.desc("occurredAt"), Sort.Order.desc("receivedAt"), Sort.Order.asc("eventId"));
        var result = this.repository.findAll(
                DeviceAuditEventJpaRepository.filter(serviceInstanceId, action, from, to),
                PageRequest.of(pageNumber, pageSize, sort));
        var statusById = this.changeRequests.find(result.getContent().stream()
                .filter(e -> DeviceEventChangeRequests.hasChangeRequest(e.getAction()))
                .map(DeviceAuditEventEntity::getChangeLogEntryId).toList());
        var items = result.getContent().stream()
                .map(e -> this.toStoredEvent(e, statusById.get(e.getChangeLogEntryId()))).toList();
        return new DeviceAuditEventPage(items, pageNumber, pageSize, result.getTotalElements(), result.getTotalPages());
    }

    /**
     * Appends a bounded number of PENDING events (oldest first) with attempts left and their backoff passed to the
     * change log; returns how many were tried.
     */
    public int appendPendingToChangeLog() {
        if (this.changeLogService() == null) {
            return 0;
        }
        var pending = this.repository.findRetryable(DeviceAuditEventChangeLogStatus.PENDING,
                this.properties.getChangeLogMaxAttempts(), Instant.now(this.clock),
                PageRequest.of(0, Math.max(1, this.properties.getChangeLogRetryBatchSize())));
        pending.forEach(this::appendToChangeLog);
        if (!pending.isEmpty()) {
            LOG.info("Retried the change log append of {} pending device audit events", pending.size());
        }
        return pending.size();
    }

    /** Records the change requests still missing for the review of applied changes (bounded number per run). */
    public int recordPendingChangeRequests() {
        var pending = this.repository.findByChangeRequestToRecordTrueOrderByReceivedAtDesc(
                PageRequest.of(0, Math.max(1, this.properties.getChangeLogRetryBatchSize())));
        pending.forEach(this::recordChangeRequest);
        return pending.size();
    }

    private void recordChangeRequest(DeviceAuditEventEntity entity) {
        if (entity.getChangeRequestToRecord() && this.changeRequests.record(entity, this.fromJson(entity.getDetails()))) {
            entity.setChangeRequestToRecord(false);
            try {
                this.repository.save(entity);
            } catch (RuntimeException e) {
                // Recorded again by the next run, which does nothing: the change request has the id of the event
                LOG.warn("Storing the review state of device audit event [eventId='{}'] failed: {}",
                        entity.getEventId(), e.toString());
            }
        }
    }

    /**
     * An orderId must not reference an order of another service instance (400 with the errors per event). Unknown
     * order ids are accepted (e.g. an order that is not stored yet). changeRequestId and jobId are not verified: the
     * SLM core has no store to check them against (jobs live in the ansible service).
     */
    private void checkOrderReferences(UUID serviceInstanceId, List<ValidatedDeviceAuditEvent> events) {
        var errors = new ArrayList<DeviceAuditEventError>();
        var checked = new HashMap<UUID, Boolean>();
        for (int i = 0; i < events.size(); i++) {
            var orderId = events.get(i).orderId();
            if (orderId == null) {
                continue;
            }
            var foreign = checked.computeIfAbsent(orderId, id -> this.serviceOrderRepository.findById(id)
                    .map(order -> !serviceInstanceId.equals(order.getServiceInstanceId()))
                    .orElse(false));
            if (foreign) {
                errors.add(new DeviceAuditEventError(i, events.get(i).eventId().toString(), "orderId",
                        "references an order of another service instance"));
            }
        }
        if (!errors.isEmpty()) {
            throw new DeviceAuditEventValidationException(errors);
        }
    }

    /** Reporting is reserved to identities with the realm role {@code slm-device} (authority ROLE_slm-device). */
    static void checkDeviceRole(JwtAuthenticationToken jwtAuthenticationToken) {
        if (!hasDeviceRole(jwtAuthenticationToken)) {
            throw new AccessDeniedException("Reporting device audit events requires the realm role '"
                    + DeviceAuditEventsRestApiConfig.DEVICE_ROLE + "'");
        }
    }

    private static boolean hasDeviceRole(JwtAuthenticationToken jwtAuthenticationToken) {
        return DeviceIdentity.isDevice(jwtAuthenticationToken);
    }

    /**
     * Reporting is bound to the instance: the token must be issued to the instance's own client (claim {@code azp}).
     * Checked before the existence of the instance, so a foreign client learns nothing about it.
     */
    static void checkInstanceClient(UUID serviceInstanceId, JwtAuthenticationToken jwtAuthenticationToken) {
        var expectedClientId = DeviceIdentity.clientId(serviceInstanceId);
        if (!DeviceIdentity.isIssuedToInstanceClient(jwtAuthenticationToken, serviceInstanceId)) {
            throw new AccessDeniedException("Device audit events of service instance " + serviceInstanceId
                    + " can only be reported with a token of its own client '" + expectedClientId
                    + "' (claim azp); credentials come from the deployment variables SLM_CLIENT_ID and "
                    + "SLM_CLIENT_SECRET");
        }
    }

    /** The instance's own client (claim azp) with the role slm-device. */
    static boolean isInstanceClient(UUID serviceInstanceId, JwtAuthenticationToken jwtAuthenticationToken) {
        return DeviceIdentity.isBoundTo(jwtAuthenticationToken, serviceInstanceId);
    }

    /** The instance is known to the provenance (also after the undeployment) or exists live. */
    private void checkExists(UUID serviceInstanceId) throws ServiceInstanceNotFoundException {
        if (!this.instanceProvenanceAccess.exists(serviceInstanceId)
                && this.serviceInstancePersistence.getByIdUnfiltered(serviceInstanceId).isEmpty()) {
            throw new ServiceInstanceNotFoundException(serviceInstanceId);
        }
    }

    private void collect(Outcome outcome, UUID eventId, List<UUID> duplicates, List<UUID> conflicts) {
        (outcome == Outcome.DUPLICATE ? duplicates : conflicts).add(eventId);
    }

    /**
     * Access via the provenance of the instance (owner group snapshot, works after the undeployment), or via the live
     * instance for instances the provenance does not know (yet).
     */
    private void checkAccess(UUID serviceInstanceId, JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException {
        if (this.instanceProvenanceAccess.exists(serviceInstanceId)
                && this.instanceProvenanceAccess.canAccess(serviceInstanceId, jwtAuthenticationToken)) {
            return;
        }
        var userContext = UserContext.fromJwt(jwtAuthenticationToken);
        if (this.serviceInstancePersistence.getById(serviceInstanceId, userContext).isEmpty()) {
            throw new ServiceInstanceNotFoundException(serviceInstanceId);
        }
    }

    private Outcome handleExisting(ValidatedDeviceAuditEvent event, String contentHash, DeviceAuditEventEntity existing) {
        if (existing.getChangeLogStatus() == DeviceAuditEventChangeLogStatus.PENDING
                && existing.getChangeLogAttempts() < this.properties.getChangeLogMaxAttempts()) {
            // An earlier append failed or there was no change log: retry with the entry built from the stored event
            this.appendToChangeLog(existing);
        }
        if (!existing.getContentHash().equals(contentHash)) {
            LOG.warn("Device audit event [eventId='{}'] was submitted again for service instance [id='{}'] with "
                    + "content that differs from the stored event; the stored event is kept", event.eventId(),
                    existing.getServiceInstanceId());
            return Outcome.CONFLICT;
        }
        return Outcome.DUPLICATE;
    }

    private ChangeLogService changeLogService() {
        var changeLogService = this.changeLogServiceProvider.getIfAvailable();
        if (changeLogService == null && this.missingChangeLogServiceLogged.compareAndSet(false, true)) {
            LOG.warn("No ChangeLogService available: device audit events are stored, but not appended to the "
                    + "change log of the service instances");
        }
        return changeLogService;
    }

    private void appendToChangeLog(DeviceAuditEventEntity entity) {
        var changeLogService = this.changeLogService();
        if (changeLogService == null) {
            return;
        }
        var serviceInstanceId = entity.getServiceInstanceId();
        entity.setChangeLogAttempts(entity.getChangeLogAttempts() + 1);
        try {
            var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(entity,
                    this.fromJson(entity.getDetails()), this.fromJson(entity.getAdditionalFields()));
            changeLogService.append(serviceInstanceId, entry);
            this.updateChangeLogStatus(entity, DeviceAuditEventChangeLogStatus.RECORDED);
        } catch (ChangeLogConflictException e) {
            LOG.error("Device audit event [eventId='{}'] of service instance [id='{}'] conflicts with an existing "
                    + "change log entry with the same id and other content; the event is stored, but not in the "
                    + "change log", entity.getEventId(), serviceInstanceId);
            this.updateChangeLogStatus(entity, DeviceAuditEventChangeLogStatus.CONFLICT);
        } catch (ChangeLogReservedActionException e) {
            // Rejected by validation already; only reached if the change log reserves further actions
            LOG.error("The change log refused device audit event [eventId='{}'] of service instance [id='{}']: {}",
                    entity.getEventId(), serviceInstanceId, e.getMessage());
            this.updateChangeLogStatus(entity, DeviceAuditEventChangeLogStatus.REJECTED);
        } catch (RuntimeException e) {
            this.recordFailedAppend(entity, e);
        }
    }

    /**
     * A failed append: retried after a backoff (doubled per attempt, capped), or dead-lettered as FAILED once the
     * attempts are used up, so it cannot block newer events.
     */
    private void recordFailedAppend(DeviceAuditEventEntity entity, RuntimeException e) {
        var error = e.toString();
        entity.setChangeLogLastError(error.length() > DeviceAuditEventEntity.LAST_ERROR_LENGTH
                ? error.substring(0, DeviceAuditEventEntity.LAST_ERROR_LENGTH) : error);
        var attempts = entity.getChangeLogAttempts();
        if (attempts >= this.properties.getChangeLogMaxAttempts()) {
            LOG.error("Appending device audit event [eventId='{}'] to the change log of service instance [id='{}'] "
                    + "failed {} times, giving up (FAILED): {}", entity.getEventId(), entity.getServiceInstanceId(),
                    attempts, error);
            entity.setChangeLogNextAttemptAt(null);
            this.updateChangeLogStatus(entity, DeviceAuditEventChangeLogStatus.FAILED);
            return;
        }
        var nextAttemptAt = Instant.now(this.clock).plus(this.backoff(attempts));
        LOG.warn("Appending device audit event [eventId='{}'] to the change log of service instance [id='{}'] "
                + "failed (attempt {} of {}), retried at {}: {}", entity.getEventId(), entity.getServiceInstanceId(),
                attempts, this.properties.getChangeLogMaxAttempts(), nextAttemptAt, error);
        entity.setChangeLogNextAttemptAt(nextAttemptAt);
        this.updateChangeLogStatus(entity, DeviceAuditEventChangeLogStatus.PENDING);
    }

    /** Backoff after the given number of failed attempts: base * 2^(attempts - 1), at most the maximum. */
    Duration backoff(int attempts) {
        var base = this.properties.getChangeLogRetryBackoff();
        var max = this.properties.getChangeLogRetryMaxBackoff();
        var backoff = base.multipliedBy(1L << Math.min(Math.max(attempts - 1, 0), 20));
        return backoff.compareTo(max) > 0 ? max : backoff;
    }

    private void updateChangeLogStatus(DeviceAuditEventEntity entity, DeviceAuditEventChangeLogStatus status) {
        entity.setChangeLogStatus(status);
        try {
            this.repository.save(entity);
        } catch (RuntimeException e) {
            // Stays PENDING in the database: a later retry is a duplicate for the change log, which is fine
            LOG.warn("Storing the change log status of device audit event [eventId='{}'] failed: {}",
                    entity.getEventId(), e.toString());
        }
    }

    /**
     * Who submitted the events: the subject of the token, else its client id. Not preferred_username: the value ends
     * up hashed in the change log and its AAS, and must not be personal data.
     */
    static String submittedBy(JwtAuthenticationToken jwtAuthenticationToken) {
        var token = jwtAuthenticationToken.getToken();
        for (var candidate : new String[] { token.getSubject(), token.getClaimAsString("azp"),
                token.getClaimAsString("client_id") }) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return jwtAuthenticationToken.getName();
    }

    private DeviceAuditEventEntity toEntity(UUID serviceInstanceId, ValidatedDeviceAuditEvent event,
                                            String submittedBy, Instant receivedAt, String contentHash) {
        var entity = new DeviceAuditEventEntity(serviceInstanceId, event.eventId());
        entity.setOccurredAt(event.occurredAt());
        entity.setReceivedAt(receivedAt);
        entity.setSubmittedBy(submittedBy);
        entity.setSource(event.source());
        entity.setActor(event.actor());
        entity.setAction(event.action());
        entity.setPolicyId(event.policyId());
        entity.setPolicyVersion(event.policyVersion());
        entity.setPolicyHash(event.policyHash());
        entity.setFromVersion(event.fromVersion());
        entity.setToVersion(event.toVersion());
        entity.setSummary(event.summary());
        entity.setOrderId(event.orderId());
        entity.setChangeRequestId(event.changeRequestId());
        entity.setJobId(event.jobId());
        entity.setDetails(this.toJson(event.details()));
        entity.setAdditionalFields(this.toJson(event.additionalFields()));
        entity.setContentHash(contentHash);
        entity.setChangeLogStatus(DeviceAuditEventChangeLogStatus.PENDING);
        entity.setChangeRequestToRecord(DeviceEventChangeRequests.concernsChangeRequest(event.action(),
                event.changeRequestId()));
        return entity;
    }

    StoredDeviceAuditEvent toStoredEvent(DeviceAuditEventEntity entity, DeviceChangeRequests.Status status) {
        return new StoredDeviceAuditEvent(
                entity.getEventId(), entity.getChangeLogEntryId(), entity.getServiceInstanceId(),
                entity.getOccurredAt(), entity.getReceivedAt(),
                entity.getSubmittedBy(), entity.getSource(), entity.getActor(), entity.getAction(),
                entity.getPolicyId(), entity.getPolicyVersion(), entity.getPolicyHash(),
                entity.getFromVersion(), entity.getToVersion(), entity.getSummary(),
                entity.getOrderId(), entity.getChangeRequestId(), entity.getJobId(),
                this.fromJson(entity.getDetails()), this.fromJson(entity.getAdditionalFields()),
                entity.getChangeLogStatus(), entity.getChangeLogAttempts(),
                status == null ? null : new DeviceChangeRequestStatus(entity.getChangeLogEntryId(),
                        status.state().name(), status.reviewStatus() == null ? null : status.reviewStatus().name(),
                        status.reviewDueAt()));
    }

    /** SHA-256 over the canonical JSON (sorted keys) of the submitted event. */
    String contentHash(ValidatedDeviceAuditEvent event) {
        var content = new TreeMap<String, Object>();
        content.put("eventId", event.eventId().toString());
        content.put("occurredAt", event.occurredAt().toString());
        content.put("source", event.source());
        content.put("actor", event.actor());
        content.put("action", event.action());
        content.put("policyId", event.policyId());
        content.put("policyVersion", event.policyVersion());
        content.put("policyHash", event.policyHash());
        content.put("fromVersion", event.fromVersion());
        content.put("toVersion", event.toVersion());
        content.put("summary", event.summary());
        content.put("orderId", event.orderId() == null ? null : event.orderId().toString());
        content.put("changeRequestId", event.changeRequestId() == null ? null : event.changeRequestId().toString());
        content.put("jobId", event.jobId() == null ? null : event.jobId().toString());
        content.put("details", event.details());
        content.put("additionalFields", event.additionalFields());
        try {
            var json = this.canonicalJsonMapper.writeValueAsString(content);
            var digest = MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String toJson(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        return this.jsonMapper.writeValueAsString(map);
    }

    private Map<String, Object> fromJson(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return this.jsonMapper.readValue(json, MAP_TYPE);
        } catch (JacksonException e) {
            LOG.warn("Stored JSON of a device audit event could not be read: {}", e.getMessage());
            return new LinkedHashMap<>();
        }
    }
}
