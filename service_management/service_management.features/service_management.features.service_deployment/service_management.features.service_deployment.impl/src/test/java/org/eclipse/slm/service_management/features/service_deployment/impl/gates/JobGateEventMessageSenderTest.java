package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.notification_service.messaging.NotificationMessageSender;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestNotes;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.JobGateEventType;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

class JobGateEventMessageSenderTest {

    @SuppressWarnings("unchecked")
    private static JobGateEventMessageSender senderWith(ChangeRequestNotes notes) throws Exception {
        var sender = new JobGateEventMessageSender(mock(RabbitTemplate.class), mock(NotificationMessageSender.class));
        var provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(notes);
        sender.setChangeRequestNotes(provider);
        return sender;
    }

    @Test
    void gateEventOfAJobOfAChangeRequestIsNotedInItsLog() throws Exception {
        var notes = mock(ChangeRequestNotes.class);
        var job = new GatedServiceJob();
        job.setChangeRequestId(UUID.randomUUID());

        senderWith(notes).send(job, JobGateEventType.GATE_WAITING, "window closed");

        verify(notes).note(job.getChangeRequestId(), ChangeRequestEventType.JOB_GATE, "system",
                "GATE_WAITING: window closed");
    }

    @Test
    void jobWithoutChangeRequestNotesNothing() throws Exception {
        var notes = mock(ChangeRequestNotes.class);

        senderWith(notes).send(new GatedServiceJob(), JobGateEventType.GATE_OPENED, null);

        verify(notes, never()).note(any(), any(), any(), any());
    }

    @Test
    void failingNoteDoesNotBreakTheEvent() throws Exception {
        var notes = mock(ChangeRequestNotes.class);
        doThrow(new IllegalStateException("db")).when(notes).note(any(), any(), any(), any());
        var job = new GatedServiceJob();
        job.setChangeRequestId(UUID.randomUUID());

        senderWith(notes).send(job, JobGateEventType.GATE_OPENED, null);
    }
}
