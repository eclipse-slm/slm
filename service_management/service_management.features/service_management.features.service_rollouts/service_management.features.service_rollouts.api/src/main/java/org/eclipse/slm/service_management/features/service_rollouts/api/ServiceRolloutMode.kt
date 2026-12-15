package org.eclipse.slm.service_management.features.service_rollouts.api

/** What a [ServiceRollout] does to each of its service instances. */
enum class ServiceRolloutMode {
    /** Update every instance to [ServiceRollout.targetServiceOfferingVersionId]. */
    UPDATE_TO_VERSION,

    /** Roll every instance back to the version it ran on before its current one (see the instance history). */
    ROLLBACK_TO_PREVIOUS,

    /** Roll every instance back to [ServiceRollout.targetServiceOfferingVersionId]. */
    ROLLBACK_TO_VERSION
}
