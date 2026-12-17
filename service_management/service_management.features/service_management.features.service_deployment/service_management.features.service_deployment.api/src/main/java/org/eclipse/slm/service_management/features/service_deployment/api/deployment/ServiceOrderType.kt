package org.eclipse.slm.service_management.features.service_deployment.api.deployment

/** What a [ServiceOrder] did to its service instance. */
enum class ServiceOrderType {
    DEPLOY,
    UPDATE,
    ROLLBACK
}
