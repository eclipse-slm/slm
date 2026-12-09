package org.eclipse.slm.resource_management.common.resources;

import java.util.List;
import java.util.UUID;

/**
 * Request of the access check: the resources the caller wants to read submodels of.
 *
 * @param resourceIds at most {@value #MAX_RESOURCE_IDS} ids
 */
public record ResourceAccessCheckRequest(List<UUID> resourceIds) {

    /** Most ids of one request (a page of submodels of a service, not the whole inventory). */
    public static final int MAX_RESOURCE_IDS = 1000;
}
