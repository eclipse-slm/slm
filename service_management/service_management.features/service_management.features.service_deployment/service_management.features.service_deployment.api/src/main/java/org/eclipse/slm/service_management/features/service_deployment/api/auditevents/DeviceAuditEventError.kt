package org.eclipse.slm.service_management.features.service_deployment.api.auditevents

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Validation error of one event of a batch")
data class DeviceAuditEventError(
    @field:Schema(description = "Index of the event in the submitted array")
    val index: Int,
    @field:Schema(description = "eventId as submitted (may be missing or invalid)")
    val eventId: String?,
    @field:Schema(description = "Name of the invalid field")
    val field: String,
    val message: String
)

@Schema(description = "A rejected batch: nothing of the batch was stored")
data class DeviceAuditEventBatchRejection(
    val message: String,
    val errors: List<DeviceAuditEventError> = emptyList()
)
