package org.eclipse.slm.notification_service.service.app.messaging.changerequests;

import org.eclipse.slm.common.keycloak.config.KeycloakAdminClient;
import org.eclipse.slm.common.messaging.AbstractEventMessage;
import org.eclipse.slm.common.messaging.GenericMessageListener;
import org.eclipse.slm.notification_service.model.Notification;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.notification_service.persistence.api.NotificationRepository;
import org.eclipse.slm.notification_service.service.app.messaging.UserUtils;
import org.eclipse.slm.notification_service.communication.websocket.NotificationWsService;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.events.ChangeRequestEventMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Stored notifications (category CHANGE_REQUESTS) for change requests. A request that waits for a decision goes to
 * its possible approvers: the users with access to the target resource (its owner groups), narrowed to the approver
 * roles / groups of the risk class if it has any, without the requester. Outcomes (approved, rejected, executed,
 * failed, automatically approved, emergency) go to the requester and the users with access to the resource. Whether
 * a person may really approve is decided by the service management.
 */
@Component
public class ChangeRequestEventMessageListener extends GenericMessageListener<ChangeRequestEventMessage> {

    private static final Logger LOG = LoggerFactory.getLogger(ChangeRequestEventMessageListener.class);

    private final UserUtils userUtils;

    private final KeycloakAdminClient keycloakAdminClient;

    private final NotificationRepository notificationRepository;

    private final NotificationWsService notificationWsService;

    public ChangeRequestEventMessageListener(ConnectionFactory connectionFactory, RabbitTemplate rabbitTemplate,
                                             UserUtils userUtils, KeycloakAdminClient keycloakAdminClient,
                                             NotificationRepository notificationRepository,
                                             NotificationWsService notificationWsService) {
        super(ChangeRequestEventMessage.EXCHANGE_NAME,
                AbstractEventMessage.getRoutingKeyAllEvents(ChangeRequestEventMessage.ROUTING_KEY_PREFIX),
                connectionFactory, rabbitTemplate);
        this.userUtils = userUtils;
        this.keycloakAdminClient = keycloakAdminClient;
        this.notificationRepository = notificationRepository;
        this.notificationWsService = notificationWsService;
    }

    /**
     * Declares the exchange of change request events (durable topic exchange, idempotent). The installation creates
     * the exchanges of the other events; this one is declared here so that the notification service starts no matter
     * whether the installation or the service management created it before.
     */
    @Override
    protected void declareExchange(RabbitAdmin amqpAdmin) {
        amqpAdmin.declareExchange(new TopicExchange(ChangeRequestEventMessage.EXCHANGE_NAME, true, false));
    }

    @Override
    public void onMessageReceived(ChangeRequestEventMessage message) {
        try {
            for (var userId : this.recipients(message)) {
                var notification = new Notification(userId, NotificationCategory.CHANGE_REQUESTS,
                        NotificationSubCategory.CHANGE_REQUEST, notificationEventType(message.getEventType()),
                        payload(message));
                this.notificationRepository.save(notification);
                this.notificationWsService.notifyFrontend(notification);
            }
        } catch (Exception e) {
            LOG.error("Notifications of change request [{}] could not be created ({})", message.getChangeRequestId(),
                    e.getClass().getSimpleName());
        }
    }

    Set<String> recipients(ChangeRequestEventMessage message) {
        var withAccess = new LinkedHashSet<>(this.userUtils.getUserIdsFromGroups(message.getResourceOwnerGroups()));
        var recipients = new LinkedHashSet<String>();
        if (message.isDecisionPending()) {
            var restricted = !message.getApproverRoles().isEmpty() || !message.getApproverGroups().isEmpty();
            if (restricted) {
                var approvers = new LinkedHashSet<String>();
                for (var role : message.getApproverRoles()) {
                    approvers.addAll(this.keycloakAdminClient.getUserIdsAssignedToRole(role));
                }
                approvers.addAll(this.userUtils.getUserIdsFromGroups(message.getApproverGroups()));
                withAccess.retainAll(approvers);
            }
            recipients.addAll(withAccess);
            recipients.remove(message.getRequesterSubject());
        } else {
            recipients.addAll(withAccess);
            if (message.getRequesterSubject() != null) {
                recipients.add(message.getRequesterSubject());
            }
            if (message.getEventType() == ChangeRequestEventType.EMERGENCY_EXECUTED
                    || message.getEventType() == ChangeRequestEventType.REVIEW_OVERDUE) {
                // emergency changes are reviewed afterwards by another administrator (reminded when overdue)
                recipients.addAll(this.keycloakAdminClient.getUserIdsAssignedToRole("slm-admin"));
            }
        }
        return recipients;
    }

    static NotificationEventType notificationEventType(ChangeRequestEventType type) {
        return switch (type) {
            case SUBMITTED, CREATED -> NotificationEventType.CREATED;
            case FAILED -> NotificationEventType.FAILED;
            default -> NotificationEventType.UPDATED;
        };
    }

    static Map<String, Object> payload(ChangeRequestEventMessage message) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("changeRequestId", String.valueOf(message.getChangeRequestId()));
        payload.put("changeRequestEventType", message.getEventType().name());
        payload.put("title", message.getTitle());
        payload.put("action", message.getAction() == null ? null : message.getAction().name());
        payload.put("state", message.getState() == null ? null : message.getState().name());
        payload.put("riskClass", message.getRiskClass());
        payload.put("requesterName", message.getRequesterName());
        payload.put("requesterType", message.getRequesterType() == null ? null : message.getRequesterType().name());
        payload.put("decisionPending", message.isDecisionPending());
        payload.put("reasons", message.getReasons());
        payload.put("targetResourceId", message.getTargetResourceId() == null ? null
                : message.getTargetResourceId().toString());
        return payload;
    }
}
