package org.eclipse.slm.ansible_service.service.client.events;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnsibleJobEventDispatcherTest {

    private static class RecordingHandler implements AnsibleJobEventHandler {
        private final Set<String> types;
        final List<AnsibleJobEventMessage> received = new ArrayList<>();
        RuntimeException toThrow;

        RecordingHandler(String... types) {
            this.types = Set.of(types);
        }

        @Override
        public Set<String> correlationTypes() {
            return types;
        }

        @Override
        public void handle(AnsibleJobEventMessage event) {
            received.add(event);
            if (toThrow != null) {
                throw toThrow;
            }
        }
    }

    private static AnsibleJobEventMessage event(JobCorrelation correlation) {
        return new AnsibleJobEventMessage(UUID.randomUUID(), AnsibleJobStatus.SUCCESSFUL, correlation, null, null, null);
    }

    @Test
    void routesEventToHandlerOfCorrelationType() {
        var capabilityHandler = new RecordingHandler("CAPABILITY_INSTALL");
        var clusterHandler = new RecordingHandler("CLUSTER_CREATE", "CLUSTER_DELETE");
        var dispatcher = new AnsibleJobEventDispatcher(List.of(capabilityHandler, clusterHandler));

        var capabilityEvent = event(new JobCorrelation("CAPABILITY_INSTALL", UUID.randomUUID().toString()));
        var clusterEvent = event(new JobCorrelation("CLUSTER_DELETE", UUID.randomUUID().toString()));
        dispatcher.dispatch(capabilityEvent);
        dispatcher.dispatch(clusterEvent);

        assertThat(capabilityHandler.received).containsExactly(capabilityEvent);
        assertThat(clusterHandler.received).containsExactly(clusterEvent);
    }

    @Test
    void ignoresUnknownCorrelationType() {
        var handler = new RecordingHandler("CAPABILITY_INSTALL");
        var dispatcher = new AnsibleJobEventDispatcher(List.of(handler));

        assertThatCode(() -> dispatcher.dispatch(event(new JobCorrelation("SERVICE_DEPLOY", "1"))))
                .doesNotThrowAnyException();
        assertThat(handler.received).isEmpty();
    }

    @Test
    void ignoresNullCorrelationAndNullType() {
        var handler = new RecordingHandler("CAPABILITY_INSTALL");
        var dispatcher = new AnsibleJobEventDispatcher(List.of(handler));

        assertThatCode(() -> {
            dispatcher.dispatch(event(null));
            dispatcher.dispatch(event(new JobCorrelation(null, "1")));
            dispatcher.dispatch(null);
        }).doesNotThrowAnyException();
        assertThat(handler.received).isEmpty();
    }

    @Test
    void ignoresEventWithoutStatus() {
        // a status unknown to this consumer (newer ansible_service) is deserialised as null
        var handler = new RecordingHandler("CAPABILITY_INSTALL");
        var dispatcher = new AnsibleJobEventDispatcher(List.of(handler));

        dispatcher.dispatch(new AnsibleJobEventMessage(UUID.randomUUID(), null,
                new JobCorrelation("CAPABILITY_INSTALL", "1"), null, null, null));

        assertThat(handler.received).isEmpty();
    }

    @Test
    void handlerFailureDoesNotPropagate() {
        var handler = new RecordingHandler("CAPABILITY_INSTALL");
        handler.toThrow = new IllegalStateException("token=secret");
        var dispatcher = new AnsibleJobEventDispatcher(List.of(handler));

        assertThatCode(() -> dispatcher.dispatch(event(new JobCorrelation("CAPABILITY_INSTALL", "1"))))
                .doesNotThrowAnyException();
        assertThat(handler.received).hasSize(1);
    }

    @Test
    void rejectsTwoHandlersForSameType() {
        assertThatThrownBy(() -> new AnsibleJobEventDispatcher(List.of(
                new RecordingHandler("CAPABILITY_INSTALL"), new RecordingHandler("CAPABILITY_INSTALL"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CAPABILITY_INSTALL");
    }
}
