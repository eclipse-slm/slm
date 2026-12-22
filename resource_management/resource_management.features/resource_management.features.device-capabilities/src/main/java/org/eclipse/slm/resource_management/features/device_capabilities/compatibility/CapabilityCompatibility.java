package org.eclipse.slm.resource_management.features.device_capabilities.compatibility;

import org.eclipse.slm.resource_management.common.target_runtime.ImageSelection;

import java.util.UUID;

/**
 * Whether the Ansible actions of a capability can run on a resource (see
 * {@link org.eclipse.slm.resource_management.common.target_runtime.ImageSelector}).
 *
 * @param capabilityId the capability
 * @param status       {@code UNCONSTRAINED} or {@code SELECTED}: compatible; {@code NOT_PROFILED}: the resource has no
 *                     target runtime yet; {@code INCOMPATIBLE}: no image of an action fits the resource
 * @param compatible   true if the capability can be installed / used on the resource
 * @param image        image of the INSTALL action (or of the first action) on this resource, null if not compatible
 * @param message      reason if not compatible
 */
public record CapabilityCompatibility(UUID capabilityId, ImageSelection.Status status, boolean compatible, String image,
                                      String message) {
}
