package org.eclipse.slm.ansible_service.service.client.events;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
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
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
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
 * {@code ansible-job.changed}, Jackson JSON) and checks that the listener hands it to the handler of its correlation,
 * also across a restart of the broker. The broker ports are bound to fixed host ports so that they survive the restart.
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
    private static final String APPLICATION_NAME = "ansible-job-event-listener-it";
    private static final String QUEUE_NAME = "ansible.ansible-job.*@" + APPLICATION_NAME;
    private static final int AMQP_PORT = freePort();
    private static final int MANAGEMENT_PORT = freePort();

    @Container
    private static final GenericContainer<?> RABBITMQ = new GenericContainer<>(
            DockerImageName.parse("rabbitmq:4.0.5-management-alpine"))
            .withEnv("RABBITMQ_DEFAULT_USER", USER)
            .withEnv("RABBITMQ_DEFAULT_PASS", PASSWORD)
            .withExposedPorts(5672, 15672)
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withPortBindings(
                    new PortBinding(Ports.Binding.bindPort(AMQP_PORT), new ExposedPort(5672)),
                    new PortBinding(Ports.Binding.bindPort(MANAGEMENT_PORT), new ExposedPort(15672))))
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void rabbitProperties(DynamicPropertyRegistry registry) {
        registry.add("test.rabbitmq.host", RABBITMQ::getHost);
        registry.add("test.rabbitmq.port", () -> RABBITMQ.getMappedPort(5672));
        registry.add("spring.application.name", () -> APPLICATION_NAME);
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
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

    private RabbitTemplate publisher;

    @BeforeEach
    void setUp() {
        handler.received.clear();
        publisher = new RabbitTemplate(connectionFactory);
        publisher.setMessageConverter(new Jackson2JsonMessageConverter());
    }

    private static AnsibleJobEventMessage capabilityEvent(UUID jobId) {
        return new AnsibleJobEventMessage(jobId, AnsibleJobStatus.SUCCESSFUL,
                new JobCorrelation("CAPABILITY_INSTALL", UUID.randomUUID().toString()), null, null, null);
    }

    private AnsibleJobEventMessage receive(UUID jobId, int timeoutSeconds) throws InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadline) {
            var received = handler.received.poll(1, TimeUnit.SECONDS);
            if (received != null && jobId.equals(received.getJobId())) {
                return received;
            }
        }
        return null;
    }

    private Map<?, ?> managementApiGet(String path) throws Exception {
        var auth = Base64.getEncoder().encodeToString((USER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(URI.create("http://" + RABBITMQ.getHost() + ":" + MANAGEMENT_PORT + path))
                .header("Authorization", "Basic " + auth)
                .timeout(Duration.ofSeconds(5))
                .GET().build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("GET %s", path).isEqualTo(200);
        return new ObjectMapper().readValue(response.body(), Map.class);
    }

    private void awaitBrokerReady() throws InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (System.nanoTime() < deadline) {
            try {
                managementApiGet("/api/health/checks/alarms");
                return;
            } catch (Exception | AssertionError e) {
                Thread.sleep(500);
            }
        }
        throw new IllegalStateException("RabbitMQ did not come back after restart");
    }

    @Test
    void queueIsDurable() throws Exception {
        var queue = managementApiGet("/api/queues/%2F/" + URLEncoder.encode(QUEUE_NAME, StandardCharsets.UTF_8));

        assertThat(queue.get("durable")).isEqualTo(true);
        assertThat(queue.get("auto_delete")).isEqualTo(false);
        assertThat(queue.get("exclusive")).isEqualTo(false);
    }

    @Test
    void eventsAreReceivedAfterBrokerRestart() throws Exception {
        var before = UUID.randomUUID();
        publisher.convertAndSend(AnsibleJobEventMessage.EXCHANGE_NAME, "ansible-job.changed", capabilityEvent(before));
        assertThat(receive(before, 30)).isNotNull();

        DockerClientFactory.instance().client().restartContainerCmd(RABBITMQ.getContainerId()).exec();
        awaitBrokerReady();

        // published as soon as the broker is back, possibly before the listener has reconnected: queue and binding
        // must have survived the restart for the event to be kept
        var after = UUID.randomUUID();
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try {
                publisher.convertAndSend(AnsibleJobEventMessage.EXCHANGE_NAME, "ansible-job.changed",
                        capabilityEvent(after));
                break;
            } catch (RuntimeException e) {
                if (System.nanoTime() > deadline) {
                    throw e;
                }
                Thread.sleep(500);
            }
        }
        var received = receive(after, 60);
        assertThat(received).isNotNull();
        assertThat(received.getStatus()).isEqualTo(AnsibleJobStatus.SUCCESSFUL);
    }

    @Test
    void eventOnAnsibleExchangeReachesHandlerOfCorrelationType() throws Exception {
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
