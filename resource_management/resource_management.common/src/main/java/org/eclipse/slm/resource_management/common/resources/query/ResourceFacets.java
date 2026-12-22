package org.eclipse.slm.resource_management.common.resources.query;

import java.util.List;
import java.util.UUID;

/**
 * How many resources each filter value would give. Every facet respects all filters except its own. The locations are
 * counted without the ones below them.
 */
public record ResourceFacets(List<ValueCount> products, List<ValueCount> manufacturers, List<IdCount> capabilities,
                             List<IdCount> locations, List<StateCount> states) {

    public record ValueCount(String value, long count) {
    }

    public record IdCount(UUID id, long count) {
    }

    public record StateCount(ResourceState value, long count) {
    }
}
