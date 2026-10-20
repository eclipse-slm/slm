package org.eclipse.slm.ansible_service.service.client.events;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Publishes an {@link AnsibleJobEventMessage} like the ansible_service does (exchange {@code ansible}, routing key
 * {@code ansible-job.changed}, Jackson JSON) and checks that the listener hands it to the handler of its correlation.
 */
@Testcontainers
@SpringJUnitConfig(classes = {
        AnsibleJobEventListener.class,
        AnsibleJobEventDispatcher.class,
        AnsibleJobEventListenerIT.RabbitConfig.class
})
class AnsibleJobEventListenerIT {

    private static final String USER = "slm";
    private static final String PASSWORD = "slm-test";

    @Container
    private static final GenericContainer<?> RABBITMQ = new GenericContainer<>(
            DockerImageName.parse("rabbitmq:4.0.5-management-alpine"))
            .withEnv("RABBITMQ_DEFAULT_USER", USER)
            .withEnv("RABBITMQ_DEFAULT_PASS", PASSWORD)
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void rabbitProperties(DynamicPropertyRegistry registry) {
        registry.add("test.rabbitmq.host", RABBITMQ::getHost);
        registry.add("test.rabbitmq.port", () -> RABBITMQ.getMappedPort(5672));
        registry.add("spring.application.name", () -> "ansible-job-event-listener-it");
    }

    static class RecordingHandler implements AnsibleJobEventHandler {
        final BlockingQueue<AnsibleJobEventMessage> received = new LinkedBlockingQueue<>();

        @Override
        public Set<String> correlationTypes() {
            return Set.of("CAPABILITY_INSTALL");
        }

        @Override
        public void handle(AnsibleJobEventMessage event) {
            received.add(event);
        }
    }

    @Configuration
    static class RabbitConfig {
        @Bean
        ConnectionFactory connectionFactory(@Value("${test.rabbitmq.host}") String host,
                                            @Value("${test.rabbitmq.port}") int port) {
            var connectionFactory = new CachingConnectionFactory(host, port);
            connectionFactory.setUsername(USER);
            connectionFactory.setPassword(PASSWORD);
            return connectionFactory;
        }

        @Bean
        RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
            return new RabbitTemplate(connectionFactory);
        }

        @Bean
        RecordingHandler recordingHandler() {
            return new RecordingHandler();
        }
    }

    @Autowired
    private ConnectionFactory connectionFactory;

    @Autowired
    private RecordingHandler handler;

    @Test
    void eventOnAnsibleExchangeReachesHandlerOfCorrelationType() throws Exception {
        var publisher = new RabbitTemplate(connectionFactory);
        publisher.setMessageConverter(new Jackson2JsonMessageConverter());
        var capabilityJobId = UUID.randomUUID().toString();
        var jobId = UUID.randomUUID();

        // unreadable message first: must neither block the queue nor stop the listener
        publisher.send(AnsibleJobEventMessage.EXCHANGE_NAME, "ansible-job.changed",
                MessageBuilder.withBody("{not json".getBytes(StandardCharsets.UTF_8)).build());
        // event of another caller: ignored
        publisher.convertAndSend(AnsibleJobEventMessage.EXCHANGE_NAME, "ansible-job.changed",
                new AnsibleJobEventMessage(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL,
                        new JobCorrelation("SERVICE_DEPLOY", "x"), null, null, null));
        publisher.convertAndSend(AnsibleJobEventMessage.EXCHANGE_NAME, "ansible-job.changed",
                new AnsibleJobEventMessage(jobId, AnsibleJobStatus.SUCCESSFUL,
                        new JobCorrelation("CAPABILITY_INSTALL", capabilityJobId), null, null,
                        Map.of("service_meta", Map.of("url", "http://host:9000"))));

        var received = handler.received.poll(30, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(received.getJobId()).isEqualTo(jobId);
        assertThat(received.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
        assertThat(received.getCorrelation()).isEqualTo(new JobCorrelation("CAPABILITY_INSTALL", capabilityJobId));
        assertThat(received.getArtifactData()).containsEntry("service_meta", Map.of("url", "http://host:9000"));
        assertThat(handler.received.poll(1, TimeUnit.SECONDS)).isNull();
    }
}
