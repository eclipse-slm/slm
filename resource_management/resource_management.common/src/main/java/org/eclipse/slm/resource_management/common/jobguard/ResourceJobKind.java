package org.eclipse.slm.resource_management.common.jobguard;

/** Kinds of jobs the resource management starts on targets, checked by {@link ResourceJobGuard}. */
public enum ResourceJobKind {
    CAPABILITY_INSTALL(true),
    CAPABILITY_UNINSTALL(true),
    CLUSTER_CREATE(true),
    CLUSTER_SCALE(true),
    CLUSTER_DELETE(true),
    FIRMWARE_UPDATE(true),
    /** Profilers only read facts from the targets: role check only. */
    PROFILER(false),
    /** Discovery scans networks, not a resource: role check only. */
    DISCOVERY(false);

    private final boolean changesTarget;

    ResourceJobKind(boolean changesTarget) {
        this.changesTarget = changesTarget;
    }

    /** Whether the job changes its target resources, so that change control applies to them. */
    public boolean changesTarget() {
        return this.changesTarget;
    }
}
