package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.Change;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.ReviewStatus;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Change requests the SLM derives from what a device reports about changes it made on its own (local autonomy). Devices
 * have no access to the change requests API; they report audit events, and the SLM records the change request.
 */
public interface DeviceChangeRequests {

    /**
     * A change a device already applied within its autonomy, or asks to be allowed to apply.
     *
     * @param changeRequestId   id of the change request, derived from the reported event: recording it again does nothing
     * @param deviceSubject     verified identity of the device
     * @param deviceClientId    client of the device
     * @param reportedAgent     agent the device names as the one who changed something (not verified), or null
     * @param occurredAt        when the device applied it or asked
     * @param reviewDueAt       until when the device expects the review of an applied change, or null
     * @param riskClass         risk class the device gives, or null; never lowers the configured default class
     * @param reasons           why the device does not decide itself (only if it asks)
     * @param ownerGroups       groups that own the instance and are notified
     */
    record DeviceChange(UUID changeRequestId, String title, String description, UUID resourceId,
                               UUID serviceInstanceId, UUID serviceOfferingId, String deviceSubject,
                               String deviceClientId, String reportedAgent, List<Change> changes, Instant occurredAt,
                               Instant reviewDueAt, Integer riskClass, List<String> reasons,
                               List<String> ownerGroups) {
    }

    /** State of a recorded change request and of its review. */
    record Status(ChangeRequestState state, ReviewStatus reviewStatus, Instant reviewDueAt) {
    }

    /** Records the applied change as succeeded change request whose review by a person is pending. Idempotent. */
    void recordApplied(DeviceChange change);

    /**
     * Records a change the device must not decide on itself as submitted change request; always a person decides.
     * Nothing is recorded if agents may not propose changes of the risk class, if the same change of the instance is
     * already open, or if too many are open. Idempotent.
     */
    void propose(DeviceChange change);

    /**
     * The device reports the result of a change it asked for.
     *
     * @param eventId   id of the reported event, so that reporting it again gives the same answer
     * @param changes   the changes the device applied; null if it applied none (not succeeded)
     * @return true if the change request is one of the instance, was approved and waited for exactly this result. If
     * false for an applied change, the device had no approval for it: it needs a review.
     */
    boolean complete(UUID changeRequestId, UUID serviceInstanceId, UUID eventId, List<Change> changes,
                     boolean succeeded, String detail);

    /** States of the given change requests; ids without a change request of a device are missing. */
    Map<UUID, Status> findStatus(Collection<UUID> changeRequestIds);
}
