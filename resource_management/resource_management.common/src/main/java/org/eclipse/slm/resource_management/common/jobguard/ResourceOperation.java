package org.eclipse.slm.resource_management.common.jobguard;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A job about to be started by the resource management on the given resources (may be empty, e.g. for a discovery or
 * a profiler run over all resources).
 */
public record ResourceOperation(ResourceJobKind kind, List<UUID> resourceIds) {

    public ResourceOperation {
        Objects.requireNonNull(kind, "kind");
        resourceIds = resourceIds == null ? List.of()
                : resourceIds.stream().filter(Objects::nonNull).distinct().toList();
    }

    public static ResourceOperation of(ResourceJobKind kind, UUID... resourceIds) {
        return new ResourceOperation(kind, List.of(resourceIds));
    }

    public static ResourceOperation of(ResourceJobKind kind, Collection<UUID> resourceIds) {
        return new ResourceOperation(kind, resourceIds == null ? List.of() : List.copyOf(resourceIds));
    }
}
