package org.eclipse.slm.notification_service.service.app.messaging.resources;

import org.eclipse.slm.common.messaging.AbstractEventMessage;
import org.eclipse.slm.common.messaging.GenericMessageListener;
import org.eclipse.slm.notification_service.communication.websocket.NotificationWsService;
import org.eclipse.slm.notification_service.persistence.api.NotificationRepository;
import org.eclipse.slm.notification_service.service.app.messaging.UserUtils;
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.messaging.CapabilityJobEventMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.Set;

@Component
public class CapabilityJobEventMessageListener extends GenericMessageListener<CapabilityJobEventMessage> {

    private final static Logger LOG = LoggerFactory.getLogger(CapabilityJobEventMessageListener.class);

    private final UserUtils userUtils;
    private final NotificationRepository notificationRepository;
    private final NotificationWsService notificationWsService;

    protected CapabilityJobEventMessageListener(ConnectionFactory connectionFactory,
                                                RabbitTemplate rabbitTemplate,
                                                UserUtils userUtils,
                                                NotificationRepository notificationRepository,
                                                NotificationWsService notificationWsService) {
        super(CapabilityJobEventMessage.EXCHANGE_NAME, AbstractEventMessage.getRoutingKeyAllEvents(CapabilityJobEventMessage.ROUTING_KEY_PREFIX),
                connectionFactory, rabbitTemplate);
        this.userUtils = userUtils;
        this.notificationRepository = notificationRepository;
        this.notificationWsService = notificationWsService;
    }

    @Override
    public void onMessageReceived(CapabilityJobEventMessage eventMessage) {
        try {
            var ownerGroups = eventMessage.getOwnerGroups() != null ? eventMessage.getOwnerGroups() : Set.<String>of();
            var userIds = userUtils.getUserIdsFromGroups(ownerGroups);

            for (var userId : userIds) {
                var timestamp = new Date();
                var eventNotification = CapabilityJobEventMessageToNotificationMapper.INSTANCE.toNotification(eventMessage, userId, timestamp);
                notificationWsService.notifyFrontend(eventNotification);
                LOG.info("Created new notification: " + eventNotification);
            }
        } catch (Exception e) {
            LOG.error("Error processing CapabilityJobEventMessage: {}", e.getMessage(), e);
        }
    }
}
