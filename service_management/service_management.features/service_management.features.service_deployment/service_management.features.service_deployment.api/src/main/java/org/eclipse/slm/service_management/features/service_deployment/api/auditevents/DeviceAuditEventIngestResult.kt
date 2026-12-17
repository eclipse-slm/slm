package org.eclipse.slm.service_management.features.service_deployment.api.auditevents

import io.swagger.v3.oas.annotations.media.Schema
import java.util.UUID

@Schema(description = "Result of an accepted batch of device audit events")
data class DeviceAuditEventIngestResult(
    @field:Schema(description = "Event ids stored by this request")
    val accepted: List<UUID>,
    @field:Schema(description = "Event ids that were already stored for this service instance with the same content "
            + "(or occurred twice in this batch); not stored again")
    val duplicates: List<UUID>,
    @field:Schema(description = "Event ids that were already stored for this service instance with OTHER content "
            + "(or occurred twice in this batch with other content); the stored event is kept, the submitted one is dropped")
    val conflicts: List<UUID> = emptyList()
)
