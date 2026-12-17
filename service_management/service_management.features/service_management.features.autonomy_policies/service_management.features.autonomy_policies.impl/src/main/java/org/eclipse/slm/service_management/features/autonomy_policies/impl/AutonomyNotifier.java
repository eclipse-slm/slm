package org.eclipse.slm.service_management.features.autonomy_policies.impl;

import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.service_management.features.autonomy_policies.api.AutonomyAuditAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.UUID;

/**
 * Informs the reviewers of a policy (information, not an approval request). Messages are sent after the surrounding
 * transaction has committed, so nobody is informed about something that was rolled back.
 */
@Component
public class AutonomyNotifier {

    private static final Logger LOG = LoggerFactory.getLogger(AutonomyNotifier.class);

    private final ObjectProvider<NotificationMessageSender> notificationMessageSender;

    public AutonomyNotifier(ObjectProvider<NotificationMessageSender> notificationMessageSender) {
        this.notificationMessageSender = notificationMessageSender;
    }

    /** Payload of autonomy notifications. */
    public record AutonomyNotification(UUID policyId, Integer policyVersion, String policyName,
                                       AutonomyAuditAction kind, UUID changeRequestId, String message) {
    }

    public void notify(Collection<String> userIds, AutonomyNotification notification) {
        if (userIds.isEmpty()) {
            return;
        }
        Runnable send = () -> {
            var sender = notificationMessageSender.getIfAvailable();
            if (sender == null) {
                LOG.warn("No notification sender available, autonomy notification not sent: {}", notification);
                return;
            }
            for (var userId : userIds) {
                try {
                    sender.sendMessage(new NotificationEventMessage(userId, NotificationCategory.CHANGE_REQUESTS,
                            NotificationSubCategory.AUTONOMY, eventType(notification.kind()), notification));
                } catch (RuntimeException e) {
                    LOG.warn("Failed to send autonomy notification to user {}: {}", userId, e.getMessage());
                }
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    private static NotificationEventType eventType(AutonomyAuditAction kind) {
        return switch (kind) {
            case AUTO_APPROVED, POLICY_APPROVED -> NotificationEventType.ADDED;
            case ESCALATED, REVIEW_OVERDUE -> NotificationEventType.FAILED;
            default -> NotificationEventType.MODIFIED;
        };
    }
}
