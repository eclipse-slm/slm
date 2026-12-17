package org.eclipse.slm.service_management.features.service_deployment.api.deployment

/** State of the post-deployment verification of an order. */
enum class VerificationState {
    /** Observation window running. */
    PENDING,
    /** All checks passed during the window. */
    PASSED,
    /** A check failed, the service was rolled back (or the rollback was attempted). */
    FAILED,
    /** The window ended without a single passed check (checks errored, e.g. device unreachable or no CHECK action). */
    INCONCLUSIVE,
    /** Verification stopped, e.g. because the instance was changed or deleted meanwhile. */
    ABORTED
}
