package org.eclipse.slm.notification_service.messaging;

import org.eclipse.slm.common.messaging.MessageConverters;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageProperties;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A notification sent by a service must be readable by the notification service (same converter on both sides). */
class NotificationEventMessageJsonTest {

    @Test
    void messageSurvivesTheRoundTripThroughTheRabbitConverter() {
        var sent = new NotificationEventMessage("user-1", NotificationCategory.RESOURCES,
                NotificationSubCategory.CLUSTER, NotificationEventType.FAILED, Map.of("clusterId", "c-1"));

        var message = MessageConverters.json().toMessage(sent, new MessageProperties());
        var received = MessageConverters.read(message, NotificationEventMessage.class);

        assertThat(received.getUserId()).isEqualTo("user-1");
        assertThat(received.getCategory()).isEqualTo(NotificationCategory.RESOURCES);
        assertThat(received.getSubCategory()).isEqualTo(NotificationSubCategory.CLUSTER);
        assertThat(received.getNotificationEventType()).isEqualTo(NotificationEventType.FAILED);
        assertThat(received.getTimestamp()).isEqualTo(sent.getTimestamp());
        assertThat(received.getPayload()).isEqualTo(Map.of("clusterId", "c-1"));
        assertThat(received.getEventType()).isEqualTo(NotificationMessageEventType.NOTIFY);
        assertThat(received.getRoutingKey()).isEqualTo(sent.getRoutingKey());
        assertThat(received.getExchangeName()).isEqualTo(NotificationEventMessage.EXCHANGE_NAME);
    }

    @Test
    void messageWithoutPayloadSurvivesTheRoundTrip() {
        var sent = new NotificationEventMessage("user-2", NotificationCategory.RESOURCES,
                NotificationSubCategory.CLUSTER, NotificationEventType.FAILED, null);

        var received = MessageConverters.read(MessageConverters.json().toMessage(sent, new MessageProperties()),
                NotificationEventMessage.class);

        assertThat(received.getUserId()).isEqualTo("user-2");
        assertThat(received.getPayload()).isNull();
    }
}
