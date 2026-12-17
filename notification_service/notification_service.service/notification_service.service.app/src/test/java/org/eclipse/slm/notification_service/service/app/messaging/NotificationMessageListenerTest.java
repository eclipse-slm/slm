package org.eclipse.slm.notification_service.service.app.messaging;

import org.eclipse.slm.notification_service.communication.websocket.NotificationWsService;
import org.eclipse.slm.notification_service.messaging.NotificationEventMessage;
import org.eclipse.slm.notification_service.model.NotificationCategory;
import org.eclipse.slm.notification_service.model.NotificationEventType;
import org.eclipse.slm.notification_service.model.NotificationSubCategory;
import org.eclipse.slm.notification_service.persistence.api.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationMessageListenerTest {

    @Test
    void notificationRefusedByTheDatabaseIsDroppedNotRedelivered() throws Exception {
        var repository = mock(NotificationRepository.class);
        var ws = mock(NotificationWsService.class);
        when(repository.save(any())).thenThrow(new DataIntegrityViolationException("CONSTRAINT sub_category failed"));
        var listener = new NotificationMessageListener(repository, ws, mock(ConnectionFactory.class), mock(RabbitTemplate.class));

        assertThatCode(() -> listener.onMessageReceived(new NotificationEventMessage("user", NotificationCategory.SERVICES,
                NotificationSubCategory.SERVICE, NotificationEventType.FAILED, Map.of())))
                .doesNotThrowAnyException();
        verify(ws, never()).notifyFrontend(any(org.eclipse.slm.notification_service.model.Notification.class));
    }
}
