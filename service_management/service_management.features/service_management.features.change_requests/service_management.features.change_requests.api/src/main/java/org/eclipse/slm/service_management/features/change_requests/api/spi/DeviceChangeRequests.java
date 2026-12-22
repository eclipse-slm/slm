package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.Change;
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
     * A change a device already applied within its autonomy.
     *
     * @param changeRequestId   id of the change request, derived from the reported event: recording it again does nothing
     * @param deviceSubject     verified identity of the device
     * @param deviceClientId    client of the device
     * @param reportedAgent     agent the device names as the one who changed something (not verified), or null
     * @param reviewDueAt       until when the device expects the review, or null
     * @param ownerGroups       groups that own the instance and are notified
     */
    record AppliedDeviceChange(UUID changeRequestId, String title, String description, UUID resourceId,
                               UUID serviceInstanceId, UUID serviceOfferingId, String deviceSubject,
                               String deviceClientId, String reportedAgent, List<Change> changes, Instant appliedAt,
                               Instant reviewDueAt, List<String> ownerGroups) {
    }

    /** Review of a recorded change. */
    record Review(ReviewStatus status, Instant dueAt) {
    }

    /** Records the applied change as succeeded change request whose review by a person is pending. Idempotent. */
    void recordApplied(AppliedDeviceChange change);

    /** Reviews of the given change requests; ids without a change request of a device are missing. */
    Map<UUID, Review> findReviews(Collection<UUID> changeRequestIds);
}
