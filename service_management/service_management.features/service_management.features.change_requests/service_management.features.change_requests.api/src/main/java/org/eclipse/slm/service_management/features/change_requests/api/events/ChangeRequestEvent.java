package org.eclipse.slm.service_management.features.change_requests.api.events;

import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestEventType;
import org.eclipse.slm.service_management.features.change_requests.api.ChangeRequestState;
import org.eclipse.slm.service_management.features.change_requests.api.RequesterType;

import java.time.Instant;
import java.util.UUID;

/**
 * Published (as Spring application event after commit, and to RabbitMQ for the notification service) on every change
 * of a change request. Listeners read details via
 * {@link org.eclipse.slm.service_management.features.change_requests.api.spi.ChangeRequestQueries}.
 */
public record ChangeRequestEvent(UUID changeRequestId, ChangeRequestEventType type, ChangeRequestState state,
                                 String title, int riskClass, RequesterType requesterType, UUID targetResourceId,
                                 UUID targetServiceInstanceId, Instant occurredAt) {
}
