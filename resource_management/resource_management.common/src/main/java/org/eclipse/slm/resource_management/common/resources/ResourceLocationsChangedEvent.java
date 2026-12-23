package org.eclipse.slm.resource_management.common.resources;

import java.util.List;
import java.util.UUID;

/** The location of these resources was set or removed. Published as Spring event. */
public record ResourceLocationsChangedEvent(List<UUID> resourceIds) {
}
