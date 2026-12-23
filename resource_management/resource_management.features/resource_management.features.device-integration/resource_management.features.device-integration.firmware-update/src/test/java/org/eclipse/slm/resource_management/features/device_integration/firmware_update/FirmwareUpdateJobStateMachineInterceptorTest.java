package org.eclipse.slm.resource_management.features.device_integration.firmware_update;

import org.eclipse.slm.resource_management.features.device_integration.firmware_update.messaging.FirmwareUpdateJobEventMessageSender;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.FirmwareUpdateJob;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.FirmwareUpdateJobEvent;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.FirmwareUpdateJobFailureReason;
import org.eclipse.slm.resource_management.features.device_integration.firmware_update.model.FirmwareUpdateJobState;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.support.MessageBuilder;
import reactor.core.publisher.Mono;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FirmwareUpdateJobStateMachineInterceptorTest {

    private final FirmwareUpdateJobJpaRepository jobs = mock(FirmwareUpdateJobJpaRepository.class);
    private final FirmwareUpdateJobStateMachineInterceptor interceptor = new FirmwareUpdateJobStateMachineInterceptor(
            jobs, mock(FirmwareUpdateJobStateTransitionJpaRepository.class), mock(FirmwareUpdateJobEventMessageSender.class));

    /** E.g. the credentials cannot be read: the job fails while the caller still holds the version saved before. */
    @Test
    void aFailureRightAtTheStartIsSavedOnTheCurrentRecord() throws Exception {
        var id = UUID.randomUUID();
        var outdated = job(id);
        var stored = job(id);
        stored.setFailureReason(FirmwareUpdateJobFailureReason.UNKNOWN_ERROR);
        when(jobs.findById(id)).thenReturn(Optional.of(stored));
        var stateMachine = new FirmwareUpdateJobStateMachineFactory(interceptor)
                .create(outdated, mock(FirmwareUpdateJobStateMachineListener.class));

        stateMachine.sendEvent(Mono.just(MessageBuilder.withPayload(FirmwareUpdateJobEvent.PREPARATION_FAILED)
                .setHeader("firmwareUpdateJob", outdated).build())).blockLast();

        assertThat(stored.getState()).isEqualTo(FirmwareUpdateJobState.FAILED);
        assertThat(stored.getFailureReason()).isEqualTo(FirmwareUpdateJobFailureReason.UNKNOWN_ERROR);
        verify(jobs).save(stored);
        verify(jobs, never()).save(outdated);
    }

    private static FirmwareUpdateJob job(UUID id) {
        var job = new FirmwareUpdateJob(id, UUID.randomUUID(), "driver", "nameplate", "user-1");
        job.setState(FirmwareUpdateJobState.PREPARING);
        return job;
    }
}
