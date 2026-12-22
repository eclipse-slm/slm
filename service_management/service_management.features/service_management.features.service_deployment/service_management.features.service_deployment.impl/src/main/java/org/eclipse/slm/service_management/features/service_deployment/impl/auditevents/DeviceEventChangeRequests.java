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
import java.util.UUID;

/**
 * Review of the changes a device applied on its own: every event {@value #ACTION_APPLIED} becomes a change request with
 * a pending review, which a person confirms in the SLM; the device reads the result with its events. The id of the
 * change request is the id of the change log entry of the event, so an event never gets a second one.
 */
@Component
public class DeviceEventChangeRequests {

    private static final Logger LOG = LoggerFactory.getLogger(DeviceEventChangeRequests.class);

    /** Action of an event that reports a change the device applied on its own. */
    public static final String ACTION_APPLIED = "LOCAL_CHANGE_APPLIED";

    /** Details of such an event: the changed keys with their new values, and until when the device expects the review. */
    static final String DETAIL_CHANGES = "changes";
    static final String DETAIL_REVIEW_DUE_AT = "reviewDueAt";

    private final ObjectProvider<DeviceChangeRequests> deviceChangeRequests;
    private final ServiceInstancePersistence serviceInstancePersistence;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public DeviceEventChangeRequests(ObjectProvider<DeviceChangeRequests> deviceChangeRequests,
                               ServiceInstancePersistence serviceInstancePersistence) {
        this.deviceChangeRequests = deviceChangeRequests;
        this.serviceInstancePersistence = serviceInstancePersistence;
    }

    static boolean needsReview(String action) {
        return ACTION_APPLIED.equals(action);
    }

    /**
     * Records the change request of the event.
     *
     * @return false if it has to be tried again; true if it is recorded, or there is nothing to review any more because
     * the instance was undeployed
     */
    boolean record(DeviceAuditEventEntity event, Map<String, Object> details) {
        try {
            var provider = this.deviceChangeRequests.getIfAvailable();
            if (provider == null) {
                return false;
            }
            var instance = this.serviceInstancePersistence.getByIdUnfiltered(event.getServiceInstanceId());
            if (instance.isEmpty() || instance.get().getResourceId() == null) {
                return true;
            }
            var ownerGroups = this.serviceInstancePersistence.getOwnerGroups(event.getServiceInstanceId());
            provider.recordApplied(new DeviceChangeRequests.AppliedDeviceChange(event.getChangeLogEntryId(),
                    "Local change on the device" + (event.getSummary() == null ? "" : ": " + event.getSummary()),
                    details.get("reason") instanceof String reason ? reason : null,
                    instance.get().getResourceId(), event.getServiceInstanceId(),
                    instance.get().getServiceOfferingId(), event.getSubmittedBy(),
                    DeviceIdentity.clientId(event.getServiceInstanceId()), event.getActor(),
                    this.changes(details.get(DETAIL_CHANGES)), event.getOccurredAt(),
                    details.get(DETAIL_REVIEW_DUE_AT) instanceof String dueAt
                            ? DeviceAuditEventValidator.parseInstant(dueAt) : null,
                    ownerGroups == null ? List.of() : List.copyOf(ownerGroups)));
            return true;
        } catch (RuntimeException e) {
            LOG.warn("Change request for the review of device audit event [eventId='{}'] of service instance [id='{}'] "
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
