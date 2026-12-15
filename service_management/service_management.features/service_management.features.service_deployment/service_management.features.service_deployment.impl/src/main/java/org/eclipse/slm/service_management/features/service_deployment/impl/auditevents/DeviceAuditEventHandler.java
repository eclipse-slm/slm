package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventIngestResult;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventPage;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.StoredDeviceAuditEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogService;
import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstanceNotFoundException;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogConflictException;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Stores audit events that devices report late (store-and-forward) and appends them to the change log (provenance)
 * of the service instance.
 *
 * <ul>
 *     <li>Access: the caller must have access to the service instance (same check as the other service instance
 *     endpoints); otherwise the instance is reported as not found.</li>
 *     <li>Validation: the whole batch is validated before anything is stored ({@link DeviceAuditEventValidator}).</li>
 *     <li>Idempotency: the eventId is the primary key. An eventId that is already stored is a duplicate and is not
 *     stored again, even if its content differs (logged as warning).</li>
 *     <li>Change log: every accepted event is appended to the {@link ChangeLogService}, with an entry built from the
 *     stored event only ({@link DeviceAuditEventChangeLogMapper}), so a retry is identical to the first attempt. The
 *     change log status of the event is kept ({@link DeviceAuditEventChangeLogStatus}): if there is no change log or
 *     the append fails (e.g. database or AAS temporarily unavailable), the event stays {@code PENDING} and the append
 *     is retried when the device submits the event again. A conflict (the change log holds the entryId with other
 *     content) is logged as error and marked {@code CONFLICT}, not retried; the request does not fail.</li>
 * </ul>
 */
@Component
public class DeviceAuditEventHandler {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceAuditEventHandler.class);

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    private final DeviceAuditEventJpaRepository repository;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final DeviceAuditEventValidator validator;
    private final DeviceAuditEventProperties properties;
    private final ObjectProvider<ChangeLogService> changeLogServiceProvider;
    private final Clock clock;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final JsonMapper canonicalJsonMapper = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();
    private final AtomicBoolean missingChangeLogServiceLogged = new AtomicBoolean(false);

    @Autowired
    public DeviceAuditEventHandler(DeviceAuditEventJpaRepository repository,
                                   ServiceInstancePersistence serviceInstancePersistence,
                                   DeviceAuditEventValidator validator,
                                   DeviceAuditEventProperties properties,
                                   ObjectProvider<ChangeLogService> changeLogServiceProvider) {
        this(repository, serviceInstancePersistence, validator, properties, changeLogServiceProvider, Clock.systemUTC());
    }

    DeviceAuditEventHandler(DeviceAuditEventJpaRepository repository,
                            ServiceInstancePersistence serviceInstancePersistence,
                            DeviceAuditEventValidator validator,
                            DeviceAuditEventProperties properties,
                            ObjectProvider<ChangeLogService> changeLogServiceProvider,
                            Clock clock) {
        this.repository = repository;
        this.serviceInstancePersistence = serviceInstancePersistence;
        this.validator = validator;
        this.properties = properties;
        this.changeLogServiceProvider = changeLogServiceProvider;
        this.clock = clock;
    }

    public DeviceAuditEventIngestResult ingest(UUID serviceInstanceId, List<DeviceAuditEvent> events,
                                               JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException {
        this.checkAccess(serviceInstanceId, jwtAuthenticationToken);
        var validatedEvents = this.validator.validate(events);

        var submittedBy = submittedBy(jwtAuthenticationToken);
        var receivedAt = Instant.now(this.clock).truncatedTo(ChronoUnit.MILLIS);
        var accepted = new ArrayList<UUID>();
        var duplicates = new ArrayList<UUID>();
        var seenInBatch = new HashSet<UUID>();

        for (var event : validatedEvents) {
            var contentHash = this.contentHash(serviceInstanceId, event);
            if (!seenInBatch.add(event.eventId())) {
                duplicates.add(event.eventId());
                continue;
            }
            var existing = this.repository.findById(event.eventId());
            if (existing.isPresent()) {
                this.handleDuplicate(serviceInstanceId, event, contentHash, existing.get());
                duplicates.add(event.eventId());
                continue;
            }

            var entity = this.toEntity(serviceInstanceId, event, submittedBy, receivedAt, contentHash);
            try {
                entity = this.repository.saveAndFlush(entity);
            } catch (DataIntegrityViolationException e) {
                // Stored concurrently by another request with the same eventId
                LOG.info("Device audit event [eventId='{}'] was stored concurrently, treated as duplicate", event.eventId());
                duplicates.add(event.eventId());
                continue;
            }
            accepted.add(event.eventId());
            this.appendToChangeLog(entity);
        }

        LOG.info("Device audit events for service instance [id='{}'] submitted by '{}': {} accepted, {} duplicates",
                serviceInstanceId, submittedBy, accepted.size(), duplicates.size());
        return new DeviceAuditEventIngestResult(accepted, duplicates);
    }

    public DeviceAuditEventPage getEvents(UUID serviceInstanceId, String action, Instant from, Instant to,
                                          int page, int size, JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException {
        this.checkAccess(serviceInstanceId, jwtAuthenticationToken);
        var pageNumber = Math.max(page, 0);
        var pageSize = Math.min(Math.max(size, 1), this.properties.getMaxPageSize());
        var sort = Sort.by(Sort.Order.desc("occurredAt"), Sort.Order.desc("receivedAt"), Sort.Order.asc("eventId"));
        var result = this.repository.findAll(
                DeviceAuditEventJpaRepository.filter(serviceInstanceId, action, from, to),
                PageRequest.of(pageNumber, pageSize, sort));
        var items = result.getContent().stream().map(this::toStoredEvent).toList();
        return new DeviceAuditEventPage(items, pageNumber, pageSize, result.getTotalElements(), result.getTotalPages());
    }

    private void checkAccess(UUID serviceInstanceId, JwtAuthenticationToken jwtAuthenticationToken)
            throws ServiceInstanceNotFoundException {
        var userContext = UserContext.fromJwt(jwtAuthenticationToken);
        if (this.serviceInstancePersistence.getById(serviceInstanceId, userContext).isEmpty()) {
            throw new ServiceInstanceNotFoundException(serviceInstanceId);
        }
    }

    private void handleDuplicate(UUID serviceInstanceId, ValidatedDeviceAuditEvent event, String contentHash,
                                 DeviceAuditEventEntity existing) {
        if (!Objects.equals(existing.getContentHash(), contentHash)) {
            LOG.warn("Device audit event [eventId='{}'] was submitted again for service instance [id='{}'] with "
                            + "content that differs from the stored event (stored for service instance [id='{}']); "
                            + "the stored event is kept", event.eventId(), serviceInstanceId,
                    existing.getServiceInstanceId());
        }
        if (existing.getChangeLogStatus() == DeviceAuditEventChangeLogStatus.PENDING
                && serviceInstanceId.equals(existing.getServiceInstanceId())) {
            // An earlier append failed or there was no change log: retry with the entry built from the stored event
            this.appendToChangeLog(existing);
        }
    }

    private void appendToChangeLog(DeviceAuditEventEntity entity) {
        var changeLogService = this.changeLogServiceProvider.getIfAvailable();
        if (changeLogService == null) {
            if (this.missingChangeLogServiceLogged.compareAndSet(false, true)) {
                LOG.warn("No ChangeLogService available: device audit events are stored, but not appended to the "
                        + "change log of the service instances");
            }
            return;
        }
        var serviceInstanceId = entity.getServiceInstanceId();
        var entry = DeviceAuditEventChangeLogMapper.toChangeLogEntry(entity,
                this.fromJson(entity.getDetails()), this.fromJson(entity.getAdditionalFields()));
        try {
            changeLogService.append(serviceInstanceId, entry);
            this.updateChangeLogStatus(entity, DeviceAuditEventChangeLogStatus.RECORDED);
        } catch (ChangeLogConflictException e) {
            LOG.error("Device audit event [eventId='{}'] of service instance [id='{}'] conflicts with an existing "
                    + "change log entry with the same id and other content; the event is stored, but not in the "
                    + "change log", entity.getEventId(), serviceInstanceId);
            this.updateChangeLogStatus(entity, DeviceAuditEventChangeLogStatus.CONFLICT);
        } catch (RuntimeException e) {
            LOG.warn("Appending device audit event [eventId='{}'] to the change log of service instance [id='{}'] "
                    + "failed, retried when the event is submitted again: {}", entity.getEventId(),
                    serviceInstanceId, e.toString());
        }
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

    /** The authenticated principal: preferred_username (name of the token), else the subject. */
    static String submittedBy(JwtAuthenticationToken jwtAuthenticationToken) {
        var name = jwtAuthenticationToken.getName();
        if (name != null && !name.isBlank()) {
            return name;
        }
        return jwtAuthenticationToken.getToken().getSubject();
    }

    private DeviceAuditEventEntity toEntity(UUID serviceInstanceId, ValidatedDeviceAuditEvent event,
                                            String submittedBy, Instant receivedAt, String contentHash) {
        var entity = new DeviceAuditEventEntity(event.eventId());
        entity.setServiceInstanceId(serviceInstanceId);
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
        entity.setDetails(this.toJson(event.details()));
        entity.setAdditionalFields(this.toJson(event.additionalFields()));
        entity.setContentHash(contentHash);
        entity.setChangeLogStatus(DeviceAuditEventChangeLogStatus.PENDING);
        return entity;
    }

    StoredDeviceAuditEvent toStoredEvent(DeviceAuditEventEntity entity) {
        return new StoredDeviceAuditEvent(
                entity.getEventId(), entity.getServiceInstanceId(), entity.getOccurredAt(), entity.getReceivedAt(),
                entity.getSubmittedBy(), entity.getSource(), entity.getActor(), entity.getAction(),
                entity.getPolicyId(), entity.getPolicyVersion(), entity.getPolicyHash(),
                entity.getFromVersion(), entity.getToVersion(), entity.getSummary(),
                this.fromJson(entity.getDetails()), this.fromJson(entity.getAdditionalFields()),
                entity.getChangeLogStatus());
    }

    /** SHA-256 over the canonical JSON (sorted keys) of the event and the service instance it was submitted for. */
    String contentHash(UUID serviceInstanceId, ValidatedDeviceAuditEvent event) {
        var content = new TreeMap<String, Object>();
        content.put("serviceInstanceId", serviceInstanceId.toString());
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
