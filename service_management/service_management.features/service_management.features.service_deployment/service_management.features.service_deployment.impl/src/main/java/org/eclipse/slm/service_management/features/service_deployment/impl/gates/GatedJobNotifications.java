package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventType;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Notification of the requester of a gated job when it leaves the waiting state: it started, timed out, failed, or was
 * cancelled by someone else (another user, a rollback or undeployment that replaced it). Waiting, bypasses and a cancel
 * by the requester itself are not notified: the requester saw them in the response of its own request.
 */
final class GatedJobNotifications {

    private GatedJobNotifications() {
    }

    static Optional<NotificationEventMessage> of(GatedServiceJob job, JobGateEventType type, String detail) {
        var requester = job.getRequestedBy();
        if (requester == null || requester.isBlank() || "system".equals(requester)) {
            return Optional.empty();
        }
        NotificationEventType eventType;
        switch (type) {
            case GATE_OPENED -> eventType = NotificationEventType.UPDATED;
            case GATE_TIMEOUT, GATE_FAILED -> eventType = NotificationEventType.FAILED;
            case GATE_CANCELLED -> {
                if (requester.equals(job.getCancelledBy())) {
                    return Optional.empty();
                }
                eventType = NotificationEventType.DELETED;
            }
            default -> {
                return Optional.empty();
            }
        }
        return Optional.of(new NotificationEventMessage(requester, NotificationCategory.SERVICES,
                NotificationSubCategory.PRODUCTION_WINDOW, eventType, payload(job, type, detail)));
    }

    /** {@code gatedJobId}, {@code jobType}, {@code state}, {@code event}, resource / instance / order ids, {@code detail}. */
    static Map<String, Object> payload(GatedServiceJob job, JobGateEventType type, String detail) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("gatedJobId", String.valueOf(job.getId()));
        payload.put("jobType", job.getType().name());
        payload.put("state", job.getState().name());
        payload.put("event", type.name());
        putIfPresent(payload, "resourceId", job.getResourceId());
        putIfPresent(payload, "serviceInstanceId", job.getServiceInstanceId());
        putIfPresent(payload, "serviceOrderId", job.getServiceOrderId());
        putIfPresent(payload, "detail", detail);
        return payload;
    }

    private static void putIfPresent(Map<String, Object> payload, String key, Object value) {
        if (value != null) {
            payload.put(key, value.toString());
        }
    }
}
