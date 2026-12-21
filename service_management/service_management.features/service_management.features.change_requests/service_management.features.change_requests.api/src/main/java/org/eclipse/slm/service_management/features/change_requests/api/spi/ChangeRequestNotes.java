package org.eclipse.slm.service_management.features.change_requests.api.spi;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;

import java.util.UUID;

/**
 * Lets other features leave a trace in the log of a change request about something that happened to its job (e.g. the
 * job waits for a production window). Only the log is extended: no state change, no event.
 */
public interface ChangeRequestNotes {

    /** Appends the entry; unknown change requests are ignored. */
    void note(UUID changeRequestId, ChangeRequestEventType type, String actor, String message);
}
