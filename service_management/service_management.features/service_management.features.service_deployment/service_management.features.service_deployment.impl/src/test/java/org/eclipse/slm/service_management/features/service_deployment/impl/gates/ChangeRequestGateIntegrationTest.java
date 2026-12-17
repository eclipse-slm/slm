package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestType;
import org.eclipse.slm.service_management.features.change_requests.api.guard.ChangeRequestExecutionScope;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestCompletion;
import org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestExecutions;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobRequest;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobStartRefusedException;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobState;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedJobType;
import org.eclipse.slm.service_management.features.service_deployment.api.gates.GatedServiceJob;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChangeRequestGateIntegrationTest {

    private static final UUID CR = UUID.randomUUID();
    private static final UUID RESOURCE = UUID.randomUUID();

    private static ChangeRequestExecutionScope.Execution execution(ChangeRequestType type) {
        return new ChangeRequestExecutionScope.Execution(CR, type, Set.of(RESOURCE), Set.of(), "user-1");
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private static GatedServiceJob job(UUID changeRequestId) {
        var job = new GatedServiceJob();
        job.setId(UUID.randomUUID());
        job.setType(GatedJobType.UPDATE);
        job.setResourceId(RESOURCE);
        job.setChangeRequestId(changeRequestId);
        return job;
    }

    @Test
    void emergencyChangeRequestSkipsTheWindow() {
        var request = new GatedJobRequest(GatedJobType.UPDATE, RESOURCE, null, CR);
        var reason = ChangeRequestExecutionScope.runAs(execution(ChangeRequestType.EMERGENCY),
                () -> ChangeRequestGateIntegration.emergencyBypassReason(request));
        assertThat(reason).contains("Emergency change request " + CR);
    }

    @Test
    void normalChangeRequestAndNoChangeRequestDoNotSkip() {
        var request = new GatedJobRequest(GatedJobType.UPDATE, RESOURCE, null, CR);
        assertThat(ChangeRequestExecutionScope.runAs(execution(ChangeRequestType.STANDARD),
                () -> ChangeRequestGateIntegration.emergencyBypassReason(request))).isNull();
        assertThat(ChangeRequestGateIntegration.emergencyBypassReason(request)).isNull();
        // emergency of another change request does not cover this job
        var other = new GatedJobRequest(GatedJobType.UPDATE, RESOURCE, null, UUID.randomUUID());
        assertThat(ChangeRequestExecutionScope.runAs(execution(ChangeRequestType.EMERGENCY),
                () -> ChangeRequestGateIntegration.emergencyBypassReason(other))).isNull();
    }

    @Test
    void jobOfAChangeRequestStartsInsideItsExecution() throws Exception {
        var executions = mock(ChangeRequestExecutions.class);
        when(executions.executionOf(CR)).thenReturn(Optional.of(execution(ChangeRequestType.STANDARD)));
        var lifecycle = new ChangeRequestGateIntegration.ChangeRequestLifecycle(provider(executions),
                provider(mock(ChangeRequestCompletion.class)), provider(null));
        var seen = new AtomicReference<ChangeRequestExecutionScope.Execution>();

        lifecycle.aroundStart(job(CR), () -> seen.set(ChangeRequestExecutionScope.current().orElse(null)));

        assertThat(seen.get().changeRequestId()).isEqualTo(CR);
        assertThat(ChangeRequestExecutionScope.current()).isEmpty();
    }

    @Test
    void checkedExceptionOfTheStartIsPassedOn() {
        var executions = mock(ChangeRequestExecutions.class);
        when(executions.executionOf(CR)).thenReturn(Optional.of(execution(ChangeRequestType.STANDARD)));
        var lifecycle = new ChangeRequestGateIntegration.ChangeRequestLifecycle(provider(executions),
                provider(mock(ChangeRequestCompletion.class)), provider(null));

        assertThatThrownBy(() -> lifecycle.aroundStart(job(CR), () -> {
            throw new IOException("ssl");
        })).isInstanceOf(IOException.class).hasMessage("ssl");
    }

    @Test
    void startIsRefusedWhenTheChangeRequestNoLongerExecutes() {
        var executions = mock(ChangeRequestExecutions.class);
        when(executions.executionOf(CR)).thenReturn(Optional.empty());
        var lifecycle = new ChangeRequestGateIntegration.ChangeRequestLifecycle(provider(executions),
                provider(mock(ChangeRequestCompletion.class)), provider(null));
        var started = new AtomicReference<Boolean>(false);

        assertThatThrownBy(() -> lifecycle.aroundStart(job(CR), () -> started.set(true)))
                .isInstanceOf(GatedJobStartRefusedException.class).hasMessageContaining("no longer executing");
        assertThat(started.get()).isFalse();
    }

    @Test
    void jobWithoutChangeRequestJustStarts() throws Exception {
        var lifecycle = new ChangeRequestGateIntegration.ChangeRequestLifecycle(provider(null), provider(null), provider(null));
        var started = new AtomicReference<Boolean>(false);
        lifecycle.aroundStart(job(null), () -> started.set(true));
        assertThat(started.get()).isTrue();
    }

    @Test
    void endWithoutStartFailsTheChangeRequest() {
        var completion = mock(ChangeRequestCompletion.class);
        var lifecycle = new ChangeRequestGateIntegration.ChangeRequestLifecycle(provider(null), provider(completion), provider(null));
        var timedOut = job(CR);
        timedOut.setState(GatedJobState.TIMED_OUT);
        timedOut.setFailure("Production window did not open before ...");

        lifecycle.onEndedWithoutStart(timedOut);
        lifecycle.onEndedWithoutStart(job(null));

        verify(completion).complete(eq(CR), eq(false), contains("did not open"));
        verify(completion, never()).complete(eq(null), anyBoolean(), any());
    }

    @Test
    void jobOfARolloutThatEndsWithoutStartLeavesItsChangeRequestToTheRollout() {
        var completion = mock(ChangeRequestCompletion.class);
        var queries = mock(org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestQueries.class);
        var rollout = mock(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest.class);
        when(rollout.action()).thenReturn(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.ROLLOUT);
        var update = mock(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequest.class);
        when(update.action()).thenReturn(org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestAction.UPDATE);
        var updateCr = UUID.randomUUID();
        when(queries.findById(CR)).thenReturn(Optional.of(rollout));
        when(queries.findById(updateCr)).thenReturn(Optional.of(update));
        var lifecycle = new ChangeRequestGateIntegration.ChangeRequestLifecycle(provider(null), provider(completion),
                provider(queries));
        var ofRollout = job(CR);
        ofRollout.setState(GatedJobState.TIMED_OUT);
        var ofUpdate = job(updateCr);
        ofUpdate.setState(GatedJobState.TIMED_OUT);

        lifecycle.onEndedWithoutStart(ofRollout);
        lifecycle.onEndedWithoutStart(ofUpdate);

        verify(completion, never()).complete(eq(CR), anyBoolean(), any());
        verify(completion).complete(eq(updateCr), eq(false), any());
    }
}
