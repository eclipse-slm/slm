package org.eclipse.slm.ansible_service.service.client.events;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Message conversion of the listener without broker: the wire format is what the ansible_service publishes
 * (Jackson JSON with {@code __TypeId__} header).
 */
class AnsibleJobEventListenerTest {

    private static class RecordingHandler implements AnsibleJobEventHandler {
        final List<AnsibleJobEventMessage> received = new ArrayList<>();

        @Override
        public Set<String> correlationTypes() {
            return Set.of("CAPABILITY_INSTALL");
        }

        @Override
        public void handle(AnsibleJobEventMessage event) {
            received.add(event);
        }
    }

    private final RecordingHandler handler = new RecordingHandler();

    private final AnsibleJobEventListener listener =
            new AnsibleJobEventListener(null, null, new AnsibleJobEventDispatcher(List.of(handler)));

    private static Message jsonMessage(String json) {
        var properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setHeader("__TypeId__", AnsibleJobEventMessage.class.getName());
        return MessageBuilder.withBody(json.getBytes(StandardCharsets.UTF_8)).andProperties(properties).build();
    }

    @Test
    void knownEventIsDispatched() {
        var jobId = UUID.randomUUID();
        var message = new Jackson2JsonMessageConverter().toMessage(new AnsibleJobEventMessage(jobId,
                AnsibleJobStatus.SUCCESSFUL, new JobCorrelation("CAPABILITY_INSTALL", "1"), null, null, null),
                new MessageProperties());

        listener.onMessage(message);

        assertThat(handler.received).hasSize(1);
        assertThat(handler.received.get(0).getJobId()).isEqualTo(jobId);
    }

    @Test
    void eventWithUnknownStatusAndErrorCodeIsReadAndIgnored() {
        var json = "{\"jobId\":\"" + UUID.randomUUID() + "\",\"status\":\"SOME_FUTURE_STATUS\","
                + "\"correlation\":{\"type\":\"CAPABILITY_INSTALL\",\"id\":\"1\"},"
                + "\"errorCode\":\"SOME_FUTURE_ERROR\",\"eventType\":\"SOME_FUTURE_EVENT\"}";

        assertThatCode(() -> listener.onMessage(jsonMessage(json))).doesNotThrowAnyException();

        assertThat(handler.received).isEmpty();
    }
}
