package org.eclipse.slm.service_management.features.service_deployment.api.devicewindow;

import java.time.Instant;

/**
 * Production window of the resource a service instance runs on, as told to the device itself.
 *
 * @param hasWindow       whether the resource has a production window; without one {@code open} is true
 * @param open            whether the device may change something now
 * @param openUntil       end of the current window, if known
 * @param nextWindowStart start of the next window, if known
 */
public record DeviceProductionWindow(boolean hasWindow, boolean open, Instant openUntil, Instant nextWindowStart) {
}
