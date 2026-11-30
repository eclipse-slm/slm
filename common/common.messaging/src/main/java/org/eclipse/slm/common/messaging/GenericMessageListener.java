package org.eclipse.slm.common.messaging;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public abstract class GenericMessageListener<T extends AbstractEventMessage> implements MessageListener {

    private final static Logger LOG = LoggerFactory.getLogger(GenericMessageListener.class);

    private ConnectionFactory connectionFactory;

    private RabbitTemplate rabbitTemplate;

    @Value("${spring.application.name}")
    private String nameOfReceivingService;

    private final String exchangeName;

    private final String routingKeyAllEvents;

    protected GenericMessageListener(String exchangeName, String routingKeyAllEvents,
                                     ConnectionFactory connectionFactory, RabbitTemplate rabbitTemplate){
        this.connectionFactory = connectionFactory;
        this.rabbitTemplate = rabbitTemplate;
        this.exchangeName = exchangeName;
        this.routingKeyAllEvents = routingKeyAllEvents;
    }

    private SimpleMessageListenerContainer messageListenerContainer;

    @PostConstruct
    public void init()  throws Exception  {
        var queueName = this.getQueueName();
        var queue = this.createQueue(queueName);

        var amqpAdmin = this.createAmqpAdmin(rabbitTemplate.getConnectionFactory());
        this.declareExchange(amqpAdmin);
        amqpAdmin.declareQueue(queue);

        var messageListenerContainer = new SimpleMessageListenerContainer();
        messageListenerContainer.setConnectionFactory(connectionFactory);
        messageListenerContainer.setQueues(queue);
        messageListenerContainer.setMessageListener(this);
        this.configureContainer(messageListenerContainer, amqpAdmin);
        this.messageListenerContainer = messageListenerContainer;
        messageListenerContainer.start();

        var resourcesExchange = new TopicExchange(this.exchangeName);
        var binding = BindingBuilder.bind(queue).to(resourcesExchange).with(this.routingKeyAllEvents);
        amqpAdmin.declareBinding(binding);
    }

    /**
     * Name of the queue of this listener: {@code <exchange>.<routing key>@<spring.application.name>}.
     */
    protected String getQueueName() {
        return this.exchangeName + "." + this.routingKeyAllEvents + "@" + this.nameOfReceivingService;
    }

    protected String getExchangeName() {
        return this.exchangeName;
    }

    /**
     * Creates the queue of this listener. Default: non-durable (and neither exclusive nor auto-delete). Existing
     * queues keep their arguments, so overriding this for an already deployed queue name fails with
     * {@code PRECONDITION_FAILED}.
     */
    protected Queue createQueue(String queueName) {
        return new Queue(queueName, false);
    }

    /**
     * Creates the admin used to declare the queue and binding (and, via {@link #declareExchange(RabbitAdmin)}, the
     * exchange). Default: a plain {@link RabbitAdmin}.
     */
    protected RabbitAdmin createAmqpAdmin(ConnectionFactory connectionFactory) {
        return new RabbitAdmin(connectionFactory);
    }

    /**
     * Called before the queue is declared. Default: nothing is declared (the exchange is expected to exist).
     */
    protected void declareExchange(RabbitAdmin amqpAdmin) {
    }

    /**
     * Called before the listener container is started. Default: no changes.
     */
    protected void configureContainer(SimpleMessageListenerContainer messageListenerContainer, RabbitAdmin amqpAdmin) {
    }

    /**
     * The container created by {@link #init()}, {@code null} before.
     */
    protected SimpleMessageListenerContainer getMessageListenerContainer() {
        return this.messageListenerContainer;
    }

    @Override
    public void onMessage(Message message) {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();
        T typedMessage = (T) converter.fromMessage(message);
        onMessageReceived(typedMessage);
    }

    public abstract void onMessageReceived(T message);
}
