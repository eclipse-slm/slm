package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.eclipse.slm.resource_management.features.device_capabilities.jobs.messaging.CapabilityJobEventMessageSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.statemachine.StateContext;
import org.springframework.statemachine.StateMachine;
import org.springframework.statemachine.state.State;
import org.springframework.statemachine.support.StateMachineInterceptor;
import org.springframework.statemachine.transition.Transition;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.Optional;

/**
 * Persists the capability job of a state transition (header {@code capabilityJob}) <b>before</b> the state changes:
 * new state and transition record are written in one save with version check. If the save fails (e.g. the job was
 * changed concurrently), the state machine skips the state change, so no entry action runs for an unpersisted state.
 * The exception is stored as {@link #PERSISTENCE_ERROR} in the extended state for the sender of the event.
 */
@Service
public class CapabilityJobStateMachineInterceptor implements StateMachineInterceptor<CapabilityJobState, CapabilityJobEvent> {

    private final static Logger LOG = LoggerFactory.getLogger(CapabilityJobStateMachineInterceptor.class);

    /** Extended state variable holding the {@link RuntimeException} of a failed save. */
    public static final String PERSISTENCE_ERROR = "persistenceError";

    private final CapabilityJobJpaRepository capabilityJobJpaRepository;

    private final CapabilityJobEventMessageSender capabilityJobEventMessageSender;

    public CapabilityJobStateMachineInterceptor(CapabilityJobJpaRepository capabilityJobJpaRepository,
                                                CapabilityJobEventMessageSender capabilityJobEventMessageSender) {
        this.capabilityJobJpaRepository = capabilityJobJpaRepository;
        this.capabilityJobEventMessageSender = capabilityJobEventMessageSender;
    }

    @Override
    public Message<CapabilityJobEvent> preEvent(
            Message<CapabilityJobEvent> message,
            StateMachine<CapabilityJobState,
                    CapabilityJobEvent> stateMachine) {
        return message;
    }

    @Override
    public void preStateChange(State<CapabilityJobState, CapabilityJobEvent> state,
                               Message<CapabilityJobEvent> message,
                               Transition<CapabilityJobState, CapabilityJobEvent> transition,
                               StateMachine<CapabilityJobState, CapabilityJobEvent> stateMachine,
                               StateMachine<CapabilityJobState, CapabilityJobEvent> rootStateMachine) {
        var capabilityJob = capabilityJob(message);
        if (capabilityJob == null) {
            return;
        }
        var previousState = capabilityJob.getState();
        var stateTransition = new CapabilityJobStateTransition(transition.getSource().getId(), state.getId(), new Date(),
                capabilityJob);
        capabilityJob.setState(state.getId());
        capabilityJob.getStateTransitions().add(stateTransition);
        try {
            this.capabilityJobJpaRepository.save(capabilityJob);
        } catch (RuntimeException e) {
            capabilityJob.setState(previousState);
            capabilityJob.getStateTransitions().remove(stateTransition);
            LOG.warn("Persisting capability job [id={}] in state {} failed ({}), state change skipped",
                    capabilityJob.getId(), state.getId(), e.getClass().getSimpleName());
            rootStateMachine.getExtendedState().getVariables().put(PERSISTENCE_ERROR, e);
            // makes the state machine skip the state change
            throw e;
        }
    }

    @Override
    public void postStateChange(State<CapabilityJobState, CapabilityJobEvent> state,
                                Message<CapabilityJobEvent> message,
                                Transition<CapabilityJobState, CapabilityJobEvent> transition,
                                StateMachine<CapabilityJobState, CapabilityJobEvent> stateMachine,
                                StateMachine<CapabilityJobState, CapabilityJobEvent> rootStateMachine) {
        var capabilityJob = capabilityJob(message);
        if (capabilityJob == null) {
            return;
        }
        try {
            this.capabilityJobEventMessageSender.sendMessage(capabilityJob);
        } catch (Exception e) {
            LOG.error("Error while sending event message of capability job [id={}] ({})", capabilityJob.getId(),
                    e.getClass().getSimpleName());
        }
    }

    @Override
    public StateContext<CapabilityJobState, CapabilityJobEvent> preTransition(
            StateContext<CapabilityJobState, CapabilityJobEvent> stateContext) {
        return stateContext;
    }

    @Override
    public StateContext<CapabilityJobState, CapabilityJobEvent> postTransition(
            StateContext<CapabilityJobState, CapabilityJobEvent> stateContext) {
        return stateContext;
    }

    @Override
    public Exception stateMachineError(
            StateMachine<CapabilityJobState, CapabilityJobEvent> stateMachine,
            Exception e) {
        return e;
    }

    private static CapabilityJob capabilityJob(Message<CapabilityJobEvent> message) {
        return Optional.ofNullable(message)
                .map(msg -> msg.getHeaders().get("capabilityJob", CapabilityJob.class))
                .orElse(null);
    }

}
