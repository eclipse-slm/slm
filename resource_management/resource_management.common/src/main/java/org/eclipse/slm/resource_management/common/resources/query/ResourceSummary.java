package org.eclipse.slm.resource_management.common.resources.query;

import java.util.List;
import java.util.UUID;

/**
 * Numbers of all accessible resources, for the dashboard and the location view.
 *
 * @param locations resources directly at each location, without the ones below it; only locations with resources
 * @param updates   resources per product and version they can be updated to
 */
public record ResourceSummary(long total, long updateAvailable, long withoutLocation, long withoutCapability,
                              List<LocationCount> locations, List<UpdateCount> updates) {

    public record LocationCount(UUID locationId, long devices, long updateAvailable) {
    }

    public record UpdateCount(String product, String version, long devices) {
    }
}
