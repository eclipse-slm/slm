package org.eclipse.slm.resource_management.common.resources.query;

import java.util.UUID;

/**
 * Which resources are wanted; the conditions are combined with AND, null means any.
 *
 * @param q          text in hostname, IP address, product or manufacturer
 * @param locationId the location or one below it
 */
public record ResourceFilter(String q, UUID locationId, String product, String manufacturer, UUID capabilityId,
                             ResourceState state) {

    public static final ResourceFilter ALL = new ResourceFilter(null, null, null, null, null, null);

    enum Dimension { TEXT, LOCATION, PRODUCT, MANUFACTURER, CAPABILITY, STATE }
}
