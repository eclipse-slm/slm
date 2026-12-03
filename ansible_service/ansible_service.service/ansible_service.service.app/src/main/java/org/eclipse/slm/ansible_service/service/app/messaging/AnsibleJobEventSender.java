package org.eclipse.slm.ansible_service.service.app.messaging;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.common.messaging.GenericMessageSender;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

@Component
public class AnsibleJobEventSender extends GenericMessageSender<AnsibleJobEventMessage> {

    public AnsibleJobEventSender(RabbitTemplate rabbitTemplate) throws Exception {
        super(rabbitTemplate);
    }

    @Bean
    public TopicExchange ansibleExchange() {
        return new TopicExchange(AnsibleJobEventMessage.EXCHANGE_NAME, true, false);
    }
}
