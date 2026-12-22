package org.eclipse.slm.resource_management.common.production_windows;

import java.time.Instant;
import java.util.UUID;

/**
 * State of the production window of a resource now. Without a window ({@code profileId} null) jobs may always run and
 * {@code open} is true.
 *
 * @param profileId           profile of the window, null if the resource has none
 * @param detail              why the window is closed, or that it is open
 * @param openUntil           end of the current window, if the calendar tells
 * @param nextWindowStart     start of the next calendar window, if known
 * @param timeoutMinutes      how long a job waits for the window at most (null without a window)
 * @param pollIntervalSeconds how often a waiting job looks at the window (null without a window)
 */
public record ProductionWindowState(UUID resourceId, UUID profileId, boolean open, String detail, Instant openUntil,
                                    Instant nextWindowStart, Integer timeoutMinutes, Integer pollIntervalSeconds) {

    public static ProductionWindowState none(UUID resourceId) {
        return new ProductionWindowState(resourceId, null, true, "Resource has no production window", null, null,
                null, null);
    }

    public boolean hasWindow() {
        return this.profileId != null;
    }
}
