package org.eclipse.slm.service_management.features.service_rollouts.api

/**
 * What a [ServiceRollout] does to each of its service instances. Callers with the realm role `slm-agent` may only use
 * [ROLLBACK_TO_PREVIOUS].
 */
enum class ServiceRolloutMode {
    /** Update every instance to [ServiceRollout.targetServiceOfferingVersionId]. */
    UPDATE_TO_VERSION,

    /** Roll every instance back to the version it ran on before its current one (see the instance history). */
    ROLLBACK_TO_PREVIOUS,

    /**
     * Roll every instance back to [ServiceRollout.targetServiceOfferingVersionId]; instances that never ran on that
     * version are skipped (a rollback needs no approval, an update to a new version may).
     */
    ROLLBACK_TO_VERSION
}
