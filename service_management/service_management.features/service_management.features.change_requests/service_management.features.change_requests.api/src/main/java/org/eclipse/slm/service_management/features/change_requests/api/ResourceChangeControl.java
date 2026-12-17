package org.eclipse.slm.service_management.features.change_requests.api;

import java.util.UUID;

/** Change control of one resource; overrides the global setting. */
public record ResourceChangeControl(UUID resourceId, boolean enabled) {
}
