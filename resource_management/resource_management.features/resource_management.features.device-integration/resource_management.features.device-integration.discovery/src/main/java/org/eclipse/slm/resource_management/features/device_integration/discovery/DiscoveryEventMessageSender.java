package org.eclipse.slm.resource_management.features.device_integration.discovery;

import org.eclipse.slm.common.messaging.GenericMessageSender;
import org.eclipse.slm.resource_management.features.device_integration.discovery.mapper.DiscoveryJobToDiscoveryJobDTOMapper;
import org.eclipse.slm.resource_management.features.device_integration.discovery.messaging.DiscoveryJobEventMessage;
import org.eclipse.slm.resource_management.features.device_integration.discovery.messaging.DiscoveryJobEventType;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveredResource;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryJob;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class DiscoveryEventMessageSender extends GenericMessageSender<DiscoveryJobEventMessage> {

    public DiscoveryEventMessageSender(RabbitTemplate rabbitTemplate) throws Exception {
        super(rabbitTemplate);
    }

    public void sendMessage(DiscoveryJob discoveryJob, List<DiscoveredResource> discoveryResult, DiscoveryJobEventType eventType) {
        var messagingDTO = DiscoveryJobToDiscoveryJobDTOMapper.toDto(discoveryJob, discoveryResult);

        var eventMessage = new DiscoveryJobEventMessage(messagingDTO, eventType);
        this.sendMessage(eventMessage);
    }
}
