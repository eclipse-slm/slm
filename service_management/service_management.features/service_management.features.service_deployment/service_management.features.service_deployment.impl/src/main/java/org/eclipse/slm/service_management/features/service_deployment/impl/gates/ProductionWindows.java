package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.slm.resource_management.common.production_windows.ProductionWindowState;

import java.util.Optional;
import java.util.UUID;

/**
 * The production windows of the resources as the service management sees them: they belong to the resources, so the
 * resource management keeps and evaluates them. If it does not answer, the methods throw
 * {@link UnavailableException}; callers must treat that like a closed window, never like "no window".
 */
public interface ProductionWindows {

    /** State of the window assigned to the resource; without a window {@code hasWindow()} is false. */
    ProductionWindowState stateOf(UUID resourceId);

    /** State of the window of a job that already waits for the given profile; empty if the profile was deleted. */
    Optional<ProductionWindowState> stateOf(UUID resourceId, UUID profileId);

    class UnavailableException extends RuntimeException {
        public UnavailableException(String message) {
            super(message);
        }
    }
}
