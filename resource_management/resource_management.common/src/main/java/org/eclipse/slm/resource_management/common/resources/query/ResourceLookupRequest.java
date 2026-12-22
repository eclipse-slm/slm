package org.eclipse.slm.resource_management.common.resources.query;

import java.util.List;
import java.util.UUID;

public record ResourceLookupRequest(List<UUID> ids) {

    public static final int MAX_IDS = 1000;
}
