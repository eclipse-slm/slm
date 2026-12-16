package org.eclipse.slm.service_management.features.service_rollouts.impl;

import java.util.UUID;

/**
 * Post-deployment verification of the update / rollback of a target. A target whose job succeeded only counts as
 * {@code SUCCEEDED} once its verification {@link Outcome#PASSED} or if there is none ({@link Outcome#NONE}); while it
 * is {@link Outcome#PENDING} the target stays {@code RUNNING} (and counts towards {@code maxParallel}).
 *
 * <p>Extension point: the default (no bean) is "no verification". The post-deployment check of the service management
 * (eclipse-slm/slm#260) provides a bean that maps the verification state of the service order.
 */
@FunctionalInterface
public interface ServiceRolloutTargetVerification {

    /** No verification: the result of the job decides. */
    ServiceRolloutTargetVerification NONE = serviceOrderId -> Result.of(Outcome.NONE);

    enum Outcome {
        /** No verification configured for the version (or none after a rollback). */
        NONE,
        /** Verification still running. */
        PENDING,
        /** Verification passed. */
        PASSED,
        /** Verification did not pass (e.g. inconclusive or aborted); the target fails. */
        FAILED,
        /** Verification failed and the instance was rolled back automatically; the target fails and the rollout pauses. */
        ROLLED_BACK
    }

    record Result(Outcome outcome, String message) {
        public static Result of(Outcome outcome) {
            return new Result(outcome, null);
        }
    }

    /** Verification of the (successful) service order {@code serviceOrderId} of a target. */
    Result verificationOf(UUID serviceOrderId);
}
