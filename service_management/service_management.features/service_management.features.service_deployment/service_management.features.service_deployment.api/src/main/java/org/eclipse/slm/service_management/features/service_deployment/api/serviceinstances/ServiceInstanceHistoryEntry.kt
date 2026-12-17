package org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderResult
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrderType
import java.util.Date
import java.util.UUID

/** One change of a service instance (deployment, update, rollback) with the version it led to. */
data class ServiceInstanceHistoryEntry(
    val orderId: UUID,
    val timestamp: Date,
    val type: ServiceOrderType?,
    val serviceOfferingVersionId: UUID?,
    /** Version label; null if the version no longer exists or was not recorded. */
    val version: String?,
    val result: ServiceOrderResult?,
    val triggeredBy: String?,
    val reason: String?,
    val ansibleJobId: UUID?,
    /** True for the version the instance currently runs on (latest successful entry). */
    val current: Boolean,
    /** True for the entry whose version a default rollback (without target) would restore. */
    val rollbackTarget: Boolean,
    val verificationState: org.eclipse.slm.service_management.features.service_deployment.api.deployment.VerificationState?
)
