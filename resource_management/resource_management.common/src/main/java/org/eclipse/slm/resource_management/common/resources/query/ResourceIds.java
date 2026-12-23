package org.eclipse.slm.resource_management.common.resources.query;

import java.util.List;
import java.util.UUID;

/** @param truncated whether there are more than the returned ids */
public record ResourceIds(List<UUID> ids, long total, boolean truncated) {
}
