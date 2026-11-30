package org.eclipse.slm.ansible_service.service.client.events;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Hands job events of the ansible_service to the {@link AnsibleJobEventHandler} registered for the event's
 * correlation type. Events without correlation or with a type no handler owns (other callers, e.g. the
 * service_management) are ignored, as are events without status (a status unknown to this consumer, sent by a newer
 * ansible_service, is deserialised as {@code null}).
 */
@Component
public class AnsibleJobEventDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(AnsibleJobEventDispatcher.class);

    private final Map<String, AnsibleJobEventHandler> handlersByCorrelationType = new HashMap<>();

    public AnsibleJobEventDispatcher(List<AnsibleJobEventHandler> handlers) {
        for (var handler : handlers) {
            for (var type : handler.correlationTypes()) {
                var previous = this.handlersByCorrelationType.putIfAbsent(type, handler);
                if (previous != null) {
                    throw new IllegalStateException("Correlation type '" + type + "' is handled by both "
                            + previous.getClass().getSimpleName() + " and " + handler.getClass().getSimpleName());
                }
            }
        }
    }

    /** Never throws: a failing handler is logged (class name of the exception only) and the event is dropped. */
    public void dispatch(AnsibleJobEventMessage event) {
        if (event == null || event.getCorrelation() == null || event.getCorrelation().type() == null) {
            LOG.debug("Ignoring ansible job event without correlation");
            return;
        }
        var type = event.getCorrelation().type();
        if (event.getStatus() == null) {
            LOG.debug("Ignoring ansible job event of job [id='{}'] without (known) status", event.getJobId());
            return;
        }
        var handler = this.handlersByCorrelationType.get(type);
        if (handler == null) {
            LOG.debug("Ignoring ansible job event of job [id='{}'] with correlation type '{}'", event.getJobId(), type);
            return;
        }
        try {
            handler.handle(event);
        } catch (RuntimeException e) {
            LOG.error("Handling ansible job event of job [id='{}'] with correlation type '{}' failed ({})",
                    event.getJobId(), type, e.getClass().getSimpleName());
        }
    }
}
