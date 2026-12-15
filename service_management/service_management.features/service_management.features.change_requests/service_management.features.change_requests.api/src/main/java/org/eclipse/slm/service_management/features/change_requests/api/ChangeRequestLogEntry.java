package org.eclipse.slm.service_management.features.change_requests.api;

import java.time.Instant;

/** Entry of the append-only log of a change request. */
public record ChangeRequestLogEntry(Instant occurredAt, ChangeRequestEventType type, String actor, String message) {
}
