package org.eclipse.slm.resource_management.common.resources.search;

import java.util.Objects;
import java.util.UUID;

/**
 * The submodels or the installed firmware of a resource changed, so that its {@link ResourceSearchData} has to be read
 * again. Published as Spring event, handled in the background.
 *
 * @param created the resource was just created: other services (information service) still add submodels to its AAS,
 *                without telling us when they are done
 */
public record ResourceAasChangedEvent(UUID resourceId, boolean created) {

    public ResourceAasChangedEvent {
        Objects.requireNonNull(resourceId, "resourceId");
    }

    public ResourceAasChangedEvent(UUID resourceId) {
        this(resourceId, false);
    }
}
