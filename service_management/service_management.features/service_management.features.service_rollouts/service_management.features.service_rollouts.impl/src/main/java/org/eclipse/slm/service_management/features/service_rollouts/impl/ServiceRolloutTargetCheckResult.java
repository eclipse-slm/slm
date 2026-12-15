package org.eclipse.slm.service_management.features.service_rollouts.impl;

/**
 * Result of a {@link ServiceRolloutTargetCheck}.
 *
 * @param decision what happens to the target
 * @param message  shown on the target (for {@link Decision#ALLOW} a warning, may be null)
 */
public record ServiceRolloutTargetCheckResult(Decision decision, String message) {

    public enum Decision {
        /** The target may start (optionally with a warning message). */
        ALLOW,
        /** The target is skipped (does not count as failure). */
        SKIP,
        /** The target must not change: it fails when it would start (counts towards maxFailures); planning skips it. */
        BLOCK
    }

    public static ServiceRolloutTargetCheckResult allow() {
        return new ServiceRolloutTargetCheckResult(Decision.ALLOW, null);
    }

    public static ServiceRolloutTargetCheckResult warn(String message) {
        return new ServiceRolloutTargetCheckResult(Decision.ALLOW, message);
    }

    public static ServiceRolloutTargetCheckResult skip(String message) {
        return new ServiceRolloutTargetCheckResult(Decision.SKIP, message);
    }

    public static ServiceRolloutTargetCheckResult block(String message) {
        return new ServiceRolloutTargetCheckResult(Decision.BLOCK, message);
    }
}
