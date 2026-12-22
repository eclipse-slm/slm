package org.eclipse.slm.resource_management.common.resources.query;

import java.util.List;
import java.util.UUID;

/**
 * @param ids        the resources; either these or {@code filter}
 * @param filter     the resources that match it when the request arrives
 * @param locationId the new location; null: remove the location
 */
public record BulkLocationRequest(List<UUID> ids, ResourceFilter filter, UUID locationId) {

    public static final int MAX_IDS = 20_000;
}
