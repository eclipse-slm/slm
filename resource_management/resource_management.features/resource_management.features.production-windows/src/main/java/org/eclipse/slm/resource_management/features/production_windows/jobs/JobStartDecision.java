package org.eclipse.slm.resource_management.features.production_windows.jobs;

import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind;

import java.time.Instant;
import java.util.UUID;

/** Answer of {@link ResourceJobGate#decide}: whether a permitted job may start now or has to wait. */
public sealed interface JobStartDecision {

    /** All checks passed; the answer holds only for a start right now. */
    record StartNow() implements JobStartDecision {
    }

    /**
     * A production window is closed (or could not be evaluated, which counts as closed).
     *
     * @param detail              why, for users
     * @param nextWindowStart     when the windows open next according to their calendars, null if unknown
     * @param pollIntervalSeconds how often the profile of the window wants to be evaluated
     */
    record WindowClosed(String detail, Instant nextWindowStart, int pollIntervalSeconds) implements JobStartDecision {
    }

    /** Another job already waits for the window of one of the resources and goes first. */
    record OtherJobWaits(UUID gatedJobId, ResourceJobKind kind) implements JobStartDecision {
    }
}
