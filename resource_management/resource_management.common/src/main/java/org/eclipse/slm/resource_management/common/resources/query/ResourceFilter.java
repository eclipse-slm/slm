package org.eclipse.slm.resource_management.common.resources.query;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Which resources are wanted; the conditions are combined with AND, null means any.
 *
 * @param q          text in hostname, IP address, product or manufacturer
 * @param locationId the location or one below it
 * @param extensions values of the filters of {@link ResourceQueryExtension}s by their keys
 */
public record ResourceFilter(String q, UUID locationId, String product, String manufacturer, UUID capabilityId,
                             ResourceState state, Map<String, String> extensions) {

    public static final ResourceFilter ALL = new ResourceFilter(null, null, null, null, null, null);

    public ResourceFilter {
        extensions = extensions == null ? Map.of() : Map.copyOf(extensions);
    }

    public ResourceFilter(String q, UUID locationId, String product, String manufacturer, UUID capabilityId,
                          ResourceState state) {
        this(q, locationId, product, manufacturer, capabilityId, state, Map.of());
    }

    ResourceFilter withoutExtension(String key) {
        var others = new HashMap<>(this.extensions);
        others.remove(key);
        return new ResourceFilter(this.q, this.locationId, this.product, this.manufacturer, this.capabilityId, this.state, others);
    }

    enum Dimension { TEXT, LOCATION, PRODUCT, MANUFACTURER, CAPABILITY, STATE }
}
