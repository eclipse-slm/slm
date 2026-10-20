package org.eclipse.slm.ansible_service.service.client.events;

import jakarta.annotation.PreDestroy;
import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.common.messaging.AbstractEventMessage;
import org.eclipse.slm.common.messaging.GenericMessageListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.stereotype.Component;

/**
 * Receives the job events of the ansible_service (exchange {@code ansible}, routing key {@code ansible-job.*}) and
 * passes them to the {@link AnsibleJobEventDispatcher}.
 * <p>
 * Unlike the other {@code GenericMessageListener}s, the queue is durable and the declarations survive broker
 * restarts: the admin re-declares exchange, queue and binding whenever the connection is re-established, and the
 * container keeps retrying instead of stopping while the queue is missing. Events published while the receiving
 * service is down or reconnecting are kept in the queue.
 */
@Component
public class AnsibleJobEventListener extends GenericMessageListener<AnsibleJobEventMessage> {

    private static final Logger LOG = LoggerFactory.getLogger(AnsibleJobEventListener.class);

    private final AnsibleJobEventDispatcher dispatcher;

    public AnsibleJobEventListener(ConnectionFactory connectionFactory,
                                   RabbitTemplate rabbitTemplate,
                                   AnsibleJobEventDispatcher dispatcher) {
        super(AnsibleJobEventMessage.EXCHANGE_NAME,
                AbstractEventMessage.getRoutingKeyAllEvents(AnsibleJobEventMessage.ROUTING_KEY_PREFIX),
                connectionFactory, rabbitTemplate);
        this.dispatcher = dispatcher;
    }

    /** Durable: the queue (and its binding to the durable exchange) survives broker restarts. */
    @Override
    protected Queue createQueue(String queueName) {
        return QueueBuilder.durable(queueName).build();
    }

    /** Remembers its declarations and re-declares them on every new connection (e.g. after a broker restart). */
    @Override
    protected RabbitAdmin createAmqpAdmin(ConnectionFactory connectionFactory) {
        var amqpAdmin = new RabbitAdmin(connectionFactory);
        amqpAdmin.setRedeclareManualDeclarations(true);
        amqpAdmin.afterPropertiesSet();
        return amqpAdmin;
    }

    /**
     * Declares the exchange (same arguments as the ansible_service, so idempotent) before the queue is bound to it:
     * binding to a missing exchange would fail if the receiving service starts before the ansible_service.
     */
    @Override
    protected void declareExchange(RabbitAdmin amqpAdmin) {
        amqpAdmin.declareExchange(new TopicExchange(AnsibleJobEventMessage.EXCHANGE_NAME, true, false));
    }

    @Override
    protected void configureContainer(SimpleMessageListenerContainer messageListenerContainer, RabbitAdmin amqpAdmin) {
        messageListenerContainer.setAmqpAdmin(amqpAdmin);
        messageListenerContainer.setMissingQueuesFatal(false);
    }

    @PreDestroy
    public void stop() {
        var messageListenerContainer = getMessageListenerContainer();
        if (messageListenerContainer != null) {
            messageListenerContainer.stop();
        }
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
