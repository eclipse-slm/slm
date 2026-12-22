package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents;

import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.DeviceIdentity;
import org.eclipse.slm.service_management.features.change_requests.api.spi.DeviceChangeRequests;
import org.eclipse.slm.service_management.features.service_deployment.impl.serviceinstances.ServiceInstancePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Change requests of the events of a device; the device reads their state with its events:
 * <ul>
 *     <li>{@value #ACTION_APPLIED}: a change the device applied on its own, with a pending review.</li>
 *     <li>{@value #ACTION_ESCALATED}: a change the device must not decide on, submitted for approval.</li>
 *     <li>An event that names a change request (field {@code changeRequestId}) reports the result of an approved
 *     one. An applied change without a matching approval is treated like one the device applied on its own.</li>
 * </ul>
 * The id of the change request is the id of the change log entry of the event, so an event never gets a second one.
 */
@Component
public class DeviceEventChangeRequests {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceEventChangeRequests.class);

    /** Action of an event that reports a change the device applied on its own. */
    public static final String ACTION_APPLIED = "LOCAL_CHANGE_APPLIED";

    /** Action of an event that asks the SLM to decide on a change. */
    public static final String ACTION_ESCALATED = "ESCALATED";

    /** Actions of events that tell that an approved change was not applied. */
    private static final Set<String> ACTIONS_NOT_APPLIED = Set.of("LOCAL_ROLLBACK", "CHANGE_BLOCKED");

    /** Details of such an event: the changed keys with their new values, and until when the device expects the review. */
    static final String DETAIL_CHANGES = "changes";
    static final String DETAIL_REVIEW_DUE_AT = "reviewDueAt";
    static final String DETAIL_RISK_CLASS = "riskClass";
    static final String DETAIL_REASONS = "reasons";

    private final ObjectProvider<DeviceChangeRequests> deviceChangeRequests;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public DeviceEventChangeRequests(ObjectProvider<DeviceChangeRequests> deviceChangeRequests,
                               ServiceInstancePersistence serviceInstancePersistence) {
        this.deviceChangeRequests = deviceChangeRequests;
        this.serviceInstancePersistence = serviceInstancePersistence;
    }

    /** Whether the event gets a change request of its own. */
    static boolean hasChangeRequest(String action) {
        return ACTION_APPLIED.equals(action) || ACTION_ESCALATED.equals(action);
    }

    /** Whether the event gets a change request or tells the result of one. */
    static boolean concernsChangeRequest(String action, UUID namedChangeRequestId) {
        return hasChangeRequest(action) || (ACTIONS_NOT_APPLIED.contains(action) && namedChangeRequestId != null);
    }

    /**
     * Records the change request of the event, or the result it reports.
     *
     * @return false if it has to be tried again; true if it is recorded, or there is nothing to decide any more
     * because the instance was undeployed
     */
    boolean record(DeviceAuditEventEntity event, Map<String, Object> details) {
        try {
            var provider = this.deviceChangeRequests.getIfAvailable();
            if (provider == null) {
                return false;
            }
            var changes = this.changes(details.get(DETAIL_CHANGES));
            var approved = event.getChangeRequestId();
            var applied = ACTION_APPLIED.equals(event.getAction());
            if (approved != null && !ACTION_ESCALATED.equals(event.getAction())) {
                var completed = provider.complete(approved, event.getServiceInstanceId(), event.getEventId(),
                        applied ? changes : null, applied, event.getSummary());
                if (completed || !applied) {
                    return true;
                }
                LOG.warn("Device [{}] applied a change without a matching approval (change request [id='{}']), it is "
                        + "recorded for review", event.getSubmittedBy(), approved);
            }
            if (!applied && changes.isEmpty()) {
                return true;   // nothing a person could decide on
            }
            var instance = this.serviceInstancePersistence.getByIdUnfiltered(event.getServiceInstanceId());
            if (instance.isEmpty() || instance.get().getResourceId() == null) {
                return true;
            }
            var ownerGroups = this.serviceInstancePersistence.getOwnerGroups(event.getServiceInstanceId());
            var change = new DeviceChangeRequests.DeviceChange(event.getChangeLogEntryId(),
                    (applied ? "Local change on the device" : "Change proposed by the device") + (event.getSummary() == null ? "" : ": " + event.getSummary()),
                    details.get("reason") instanceof String reason ? reason : null,
                    instance.get().getResourceId(), event.getServiceInstanceId(),
                    instance.get().getServiceOfferingId(), event.getSubmittedBy(),
                    DeviceIdentity.clientId(event.getServiceInstanceId()), event.getActor(),
                    changes, event.getOccurredAt(),
                    details.get(DETAIL_REVIEW_DUE_AT) instanceof String dueAt
                            ? DeviceAuditEventValidator.parseInstant(dueAt) : null,
                    details.get(DETAIL_RISK_CLASS) instanceof Number riskClass ? riskClass.intValue() : null,
                    details.get(DETAIL_REASONS) instanceof Collection<?> reasons
                            ? reasons.stream().map(String::valueOf).toList() : List.of(),
                    ownerGroups == null ? List.of() : List.copyOf(ownerGroups));
            if (applied) {
                provider.recordApplied(change);
            } else {
                provider.propose(change);
            }
            return true;
        } catch (RuntimeException e) {
            LOG.warn("Change request of device audit event [eventId='{}'] of service instance [id='{}'] "
                    + "could not be recorded, retried later: {}", event.getEventId(), event.getServiceInstanceId(),
                    e.toString());
            return false;
        }
    }

    Map<UUID, DeviceChangeRequests.Status> find(Collection<UUID> changeRequestIds) {
        var provider = this.deviceChangeRequests.getIfAvailable();
        return provider == null || changeRequestIds.isEmpty() ? Map.of() : provider.findStatus(changeRequestIds);
    }

    private List<Change> changes(Object reported) {
        var changes = new ArrayList<Change>();
        if (reported instanceof Map<?, ?> map) {
            map.forEach((key, value) -> changes.add(new Change(String.valueOf(key), null, this.text(value))));
        }
        return changes;
    }

    private String text(Object value) {
        try {
            return value == null || value instanceof String ? (String) value : this.jsonMapper.writeValueAsString(value);
        } catch (JacksonException e) {
            return String.valueOf(value);
        }
    }
}
