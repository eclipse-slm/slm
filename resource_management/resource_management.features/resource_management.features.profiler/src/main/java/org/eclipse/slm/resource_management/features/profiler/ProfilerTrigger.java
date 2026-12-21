package org.eclipse.slm.resource_management.features.profiler;

/** Values of {@code runOn} of a profiler: events on which it runs by itself on the affected resource. */
public final class ProfilerTrigger {

    /**
     * A remote access was added to a resource. Meant for read-only probes (e.g. the target runtime probe), which run
     * without operator / change control checks as a side effect of adding the remote access.
     */
    public static final String REMOTE_ACCESS_ADDED = "REMOTE_ACCESS_ADDED";

    private ProfilerTrigger() {
    }
}
