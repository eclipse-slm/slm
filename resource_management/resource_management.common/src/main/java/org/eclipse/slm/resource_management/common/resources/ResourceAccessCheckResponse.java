package org.eclipse.slm.resource_management.common.resources;

import java.util.Set;
import java.util.UUID;

/**
 * Result of the access check.
 *
 * @param readable the requested resources whose submodels the caller may read; unknown and not permitted ids are
 *                 both missing, so the answer does not tell which resources exist
 */
public record ResourceAccessCheckResponse(Set<UUID> readable) {
}
