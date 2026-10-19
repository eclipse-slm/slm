package org.eclipse.slm.resource_management.features.capabilities.jobs;

import jakarta.annotation.PostConstruct;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.common.messaging.AbstractEventMessage;
import org.eclipse.slm.common.messaging.GenericMessageListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Receives the job events of the ansible_service (exchange {@code ansible}, routing key {@code ansible-job.*}) and
 * passes them to the {@link AnsibleJobEventDispatcher}.
 */
@Component
public class AnsibleJobEventListener extends GenericMessageListener<AnsibleJobEventMessage> {

    private static final Logger LOG = LoggerFactory.getLogger(AnsibleJobEventListener.class);

    private final RabbitTemplate rabbitTemplate;

    private final AnsibleJobEventDispatcher dispatcher;

    public AnsibleJobEventListener(ConnectionFactory connectionFactory,
                                   RabbitTemplate rabbitTemplate,
                                   AnsibleJobEventDispatcher dispatcher) {
        super(AnsibleJobEventMessage.EXCHANGE_NAME,
                AbstractEventMessage.getRoutingKeyAllEvents(AnsibleJobEventMessage.ROUTING_KEY_PREFIX),
                connectionFactory, rabbitTemplate);
        this.rabbitTemplate = rabbitTemplate;
        this.dispatcher = dispatcher;
    }

    /**
     * Declares the exchange (same arguments as the ansible_service, so idempotent) before the queue is bound to it:
     * binding to a missing exchange would fail if the resource management starts before the ansible_service.
     */
    @Override
    @PostConstruct
    public void init() throws Exception {
        var amqpAdmin = new RabbitAdmin(this.rabbitTemplate.getConnectionFactory());
        amqpAdmin.declareExchange(new TopicExchange(AnsibleJobEventMessage.EXCHANGE_NAME, true, false));
        super.init();
    }

    /**
     * Unreadable messages are dropped instead of being re-queued forever. Only the exception class is logged: the
     * message may contain payload data.
     */
    @Override
    public void onMessage(Message message) {
        try {
            super.onMessage(message);
        } catch (RuntimeException e) {
            LOG.warn("Dropping unreadable ansible job event ({})", e.getClass().getSimpleName());
        }
    }

    @Override
    public void onMessageReceived(AnsibleJobEventMessage message) {
        this.dispatcher.dispatch(message);
    }
}
