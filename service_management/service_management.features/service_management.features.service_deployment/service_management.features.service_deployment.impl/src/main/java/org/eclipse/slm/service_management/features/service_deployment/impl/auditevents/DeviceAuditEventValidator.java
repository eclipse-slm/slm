package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEvent;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventBatchTooLargeException;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventError;
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventValidationException;
import org.eclipse.slm.service_management.features.service_deployment.impl.provenance.ChangeLogReservedActions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Validates a whole batch of device audit events. All events are checked before anything is stored: if one is
 * invalid, the batch is rejected with the errors of all events, so the device does not lose events by a partially
 * stored batch.
 */
@Component
public class DeviceAuditEventValidator {

    private final DeviceAuditEventProperties properties;
    private final Clock clock;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Autowired
    public DeviceAuditEventValidator(DeviceAuditEventProperties properties) {
        this(properties, Clock.systemUTC());
    }

    DeviceAuditEventValidator(DeviceAuditEventProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * The cheap checks of the batch as a whole, made before it counts against the rate limit.
     *
     * @throws DeviceAuditEventBatchTooLargeException if the batch has more events than allowed
     * @throws DeviceAuditEventValidationException    if there is no batch
     */
    public void checkBatch(List<DeviceAuditEvent> events) {
        if (events == null) {
            throw new DeviceAuditEventValidationException(List.of(
                    new DeviceAuditEventError(-1, null, "body", "a JSON array of events is required")));
        }
        if (events.size() > properties.getMaxBatchSize()) {
            throw new DeviceAuditEventBatchTooLargeException(events.size(), properties.getMaxBatchSize());
        }
    }

    /**
     * @throws DeviceAuditEventBatchTooLargeException if the batch has more events than allowed
     * @throws DeviceAuditEventValidationException    if any event is invalid
     */
    public List<ValidatedDeviceAuditEvent> validate(List<DeviceAuditEvent> events) {
        this.checkBatch(events);

        var now = Instant.now(this.clock);
        var errors = new ArrayList<DeviceAuditEventError>();
        var validated = new ArrayList<ValidatedDeviceAuditEvent>(events.size());
        for (int i = 0; i < events.size(); i++) {
            var result = this.validate(i, events.get(i), now, errors);
            if (result != null) {
                validated.add(result);
            }
        }
        if (!errors.isEmpty()) {
            throw new DeviceAuditEventValidationException(errors);
        }
        return validated;
    }

    private ValidatedDeviceAuditEvent validate(int index, DeviceAuditEvent event, Instant now,
                                               List<DeviceAuditEventError> errors) {
        if (event == null) {
            errors.add(new DeviceAuditEventError(index, null, "event", "must be a JSON object"));
            return null;
        }
        var errorCountBefore = errors.size();
        var rawEventId = event.getEventId();
        var check = new FieldCheck(index, rawEventId, errors);

        UUID eventId = null;
        if (isBlank(rawEventId)) {
            check.error("eventId", "is required");
        } else {
            try {
                eventId = UUID.fromString(rawEventId.trim());
            } catch (IllegalArgumentException e) {
                check.error("eventId", "must be a UUID");
            }
        }

        Instant occurredAt = null;
        if (isBlank(event.getOccurredAt())) {
            check.error("occurredAt", "is required");
        } else {
            occurredAt = parseInstant(event.getOccurredAt().trim());
            if (occurredAt != null) {
                // Milliseconds, like the change log: the stored event and its change log entry stay identical
                occurredAt = occurredAt.truncatedTo(ChronoUnit.MILLIS);
            }
            if (occurredAt == null) {
                check.error("occurredAt", "must be an ISO-8601 date-time with offset, e.g. 2026-12-15T10:15:30Z");
            } else if (occurredAt.isAfter(now.plus(properties.getMaxFutureSkew()))) {
                check.error("occurredAt", "is more than " + properties.getMaxFutureSkew() + " in the future");
            } else if (occurredAt.isBefore(now.minus(properties.getMaxAge()))) {
                check.error("occurredAt", "is older than " + properties.getMaxAge() + " (maximum age of reported events)");
            }
        }

        var action = check.string("action", event.getAction(), properties.getMaxActionLength(), true);
        if (action != null && ChangeLogReservedActions.isReserved(action)) {
            check.error("action", "'" + action + "' is reserved for the SLM (" + String.join(", ",
                    ChangeLogReservedActions.ACTIONS.stream().sorted().toList()) + ")");
        }
        var source = check.string("source", event.getSource(), properties.getMaxFieldLength(), true);
        var actor = check.string("actor", event.getActor(), properties.getMaxFieldLength(), false);
        var policyId = check.string("policyId", event.getPolicyId(), properties.getMaxFieldLength(), false);
        var policyVersion = check.string("policyVersion", event.getPolicyVersion(), properties.getMaxFieldLength(), false);
        var policyHash = check.string("policyHash", event.getPolicyHash(), properties.getMaxFieldLength(), false);
        var fromVersion = check.string("fromVersion", event.getFromVersion(), properties.getMaxFieldLength(), false);
        var toVersion = check.string("toVersion", event.getToVersion(), properties.getMaxFieldLength(), false);
        var summary = check.string("summary", event.getSummary(), properties.getMaxSummaryLength(), false);

        var orderId = check.uuid("orderId", event.getOrderId());
        var changeRequestId = check.uuid("changeRequestId", event.getChangeRequestId());
        var jobId = check.uuid("jobId", event.getJobId());

        Map<String, Object> details = Map.of();
        if (event.getDetails() != null) {
            if (event.getDetails() instanceof Map<?, ?> map) {
                details = new LinkedHashMap<>();
                for (var entry : map.entrySet()) {
                    details.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                if (details.get(DeviceEventChangeRequests.DETAIL_PREVIOUS) instanceof Map<?, ?> previous) {
                    // old values of secret-looking keys are not stored: not in the event, the change log or a change request
                    var masked = new LinkedHashMap<String, Object>();
                    previous.forEach((key, value) -> masked.put(String.valueOf(key),
                            DeviceEventChangeRequests.secret(String.valueOf(key)) ? DeviceEventChangeRequests.MASK : value));
                    details.put(DeviceEventChangeRequests.DETAIL_PREVIOUS, masked);
                }
                var size = this.jsonSize(details);
                if (size > properties.getMaxDetailsBytes()) {
                    check.error("details", "is " + size + " bytes as JSON, at most " + properties.getMaxDetailsBytes()
                            + " are allowed");
                }
            } else {
                check.error("details", "must be a JSON object");
            }
        }

        var additionalFields = new LinkedHashMap<String, Object>(event.getAdditionalFields());
        if (!additionalFields.isEmpty()) {
            var size = this.jsonSize(additionalFields);
            if (size > properties.getMaxDetailsBytes()) {
                check.error(String.join(",", additionalFields.keySet()), "additional fields are " + size
                        + " bytes as JSON, at most " + properties.getMaxDetailsBytes() + " are allowed");
            }
        }

        if (errors.size() > errorCountBefore) {
            return null;
        }
        return new ValidatedDeviceAuditEvent(eventId, occurredAt, source, actor, action, policyId, policyVersion,
                policyHash, fromVersion, toVersion, summary, orderId, changeRequestId, jobId, details, additionalFields);
    }

    private int jsonSize(Object value) {
        if (value == null) {
            return 0;
        }
        try {
            return this.jsonMapper.writeValueAsString(value).getBytes(StandardCharsets.UTF_8).length;
        } catch (JacksonException e) {
            return Integer.MAX_VALUE;
        }
    }

    static Instant parseInstant(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException e2) {
                return null;
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record FieldCheck(int index, String eventId, List<DeviceAuditEventError> errors) {

        void error(String field, String message) {
            errors.add(new DeviceAuditEventError(index, eventId, field, message));
        }

        /** Optional UUID, null if absent or blank. */
        UUID uuid(String field, String value) {
            if (isBlank(value)) {
                return null;
            }
            try {
                return UUID.fromString(value.trim());
            } catch (IllegalArgumentException e) {
                this.error(field, "must be a UUID");
                return null;
            }
        }

        /** Trimmed value, null if absent or blank (and not required). */
        String string(String field, String value, int maxLength, boolean required) {
            if (isBlank(value)) {
                if (required) {
                    this.error(field, "is required");
                }
                return null;
            }
            var trimmed = value.trim();
            if (trimmed.length() > maxLength) {
                this.error(field, "is " + trimmed.length() + " characters long, at most " + maxLength + " are allowed");
            }
            return trimmed;
        }
    }
}
