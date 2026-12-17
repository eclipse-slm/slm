package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.common.messaging.GenericMessageSender;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventMessage;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventType;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/** Sends the events of gated service jobs (exchange services, routing key gated-job.&lt;type&gt;). */
@Component
public class JobGateEventMessageSender extends GenericMessageSender<JobGateEventMessage> {

    public JobGateEventMessageSender(RabbitTemplate rabbitTemplate) throws Exception {
        super(rabbitTemplate);
    }

    public void send(GatedServiceJob job, JobGateEventType type, String detail) {
        this.sendMessage(new JobGateEventMessage(job.getId(), job.getType(), job.getResourceId(),
                job.getServiceInstanceId(), job.getChangeRequestId(), job.getRequestedBy(), detail, type, job.getServiceOrderId()));
    }
}
