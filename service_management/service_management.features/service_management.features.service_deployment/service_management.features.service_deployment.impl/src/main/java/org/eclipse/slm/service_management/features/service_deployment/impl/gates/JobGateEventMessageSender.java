package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.common.messaging.GenericMessageSender;
import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventMessage;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Sends the events of gated service jobs (exchange services, routing key gated-job.&lt;type&gt;) and notifies the
 * requester when its job leaves the waiting state ({@link GatedJobNotifications}).
 */
@Component
public class JobGateEventMessageSender extends GenericMessageSender<JobGateEventMessage> {

    private static final Logger LOG = LoggerFactory.getLogger(JobGateEventMessageSender.class);

    private final NotificationMessageSender notificationMessageSender;

    public JobGateEventMessageSender(RabbitTemplate rabbitTemplate,
                                     NotificationMessageSender notificationMessageSender) throws Exception {
        super(rabbitTemplate);
        this.notificationMessageSender = notificationMessageSender;
    }

    public void send(GatedServiceJob job, JobGateEventType type, String detail) {
        this.sendMessage(new JobGateEventMessage(job.getId(), job.getType(), job.getResourceId(),
                job.getServiceInstanceId(), job.getChangeRequestId(), job.getRequestedBy(), detail, type, job.getServiceOrderId()));
        try {
            GatedJobNotifications.of(job, type, detail).ifPresent(this.notificationMessageSender::sendMessage);
        } catch (RuntimeException e) {
            LOG.warn("Notifying the requester of gated job [id='{}'] failed ({})", job.getId(),
                    e.getClass().getSimpleName());
        }
    }
}
