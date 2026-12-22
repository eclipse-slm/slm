package org.eclipse.slm.resource_management.common.resources.query;

import java.util.UUID;

public record ResourceLookupItem(UUID id, String hostname, String ip) {
}
