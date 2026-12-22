package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Tells the requester of a gated job that it started, timed out, failed or was cancelled by someone else. The payload
 * has the same keys as the one of gated service jobs.
 */
@Component
public class GatedResourceJobNotifications {

    private static final Logger LOG = LoggerFactory.getLogger(GatedResourceJobNotifications.class);

    private final NotificationMessageSender sender;

    public GatedResourceJobNotifications(NotificationMessageSender sender) {
        this.sender = sender;
    }

    void finished(GatedResourceJob job) {
        final String event;
        final NotificationEventType eventType;
        switch (job.getState()) {
            case STARTED -> {
                event = "GATE_OPENED";
                eventType = NotificationEventType.UPDATED;
            }
            case TIMED_OUT -> {
                event = "GATE_TIMEOUT";
                eventType = NotificationEventType.FAILED;
            }
            case FAILED -> {
                event = "GATE_FAILED";
                eventType = NotificationEventType.FAILED;
            }
            case CANCELLED -> {
                if (job.getRequestedBy().equals(job.getCancelledBy())) {
                    return;
                }
                event = "GATE_CANCELLED";
                eventType = NotificationEventType.DELETED;
            }
            default -> {
                return;
            }
        }
        var payload = new LinkedHashMap<String, Object>(Map.of("gatedJobId", String.valueOf(job.getId()),
                "jobType", job.getKind().name(), "state", job.getState().name(), "event", event,
                "resourceIds", job.getResourceIds().stream().map(Object::toString).collect(Collectors.joining(","))));
        if (job.getResourceIds().size() == 1) {
            payload.put("resourceId", job.getResourceIds().get(0).toString());
        }
        if (job.getFailure() != null) {
            payload.put("detail", job.getFailure());
        }
        try {
            this.sender.sendMessage(new NotificationEventMessage(job.getRequestedBy(), NotificationCategory.RESOURCES,
                    NotificationSubCategory.PRODUCTION_WINDOW, eventType, payload));
        } catch (RuntimeException e) {
            // the state of the job is stored already and must not depend on the message broker
            LOG.warn("Notification for gated job [id='{}'] not sent ({})", job.getId(), e.getClass().getSimpleName());
        }
    }
}
