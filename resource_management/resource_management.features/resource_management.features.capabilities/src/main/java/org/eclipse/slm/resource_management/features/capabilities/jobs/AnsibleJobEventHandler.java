package org.eclipse.slm.resource_management.features.capabilities.jobs;

import org.eclipse.slm.ansible_service.api.messaging.AnsibleJobEventMessage;

import java.util.Set;

/**
 * Processes job events of the ansible_service for the correlation types it owns (see
 * {@link AnsibleJobEventDispatcher}). Events are delivered at least once and in any state of the job, so
 * implementations must be idempotent: act only on final statuses and only while the target entity is in the expected
 * state.
 */
public interface AnsibleJobEventHandler {

    /** Correlation types ({@code JobCorrelation.type()}) handled by this handler. */
    Set<String> correlationTypes();

    void handle(AnsibleJobEventMessage event);
}
