package org.eclipse.slm.service_management.features.service_deployment.api.auditevents

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

@Schema(description = "A device audit event as stored by Service Management")
data class StoredDeviceAuditEvent(
    @field:Schema(description = "Event id as submitted by the device (unique per service instance)")
    val eventId: UUID,
    @field:Schema(description = "Id of the change log entry of this event: UUIDv5(namespace = serviceInstanceId, name = eventId)")
    val changeLogEntryId: UUID,
    val serviceInstanceId: UUID,
    val occurredAt: Instant,
    @field:Schema(description = "When Service Management received the event")
    val receivedAt: Instant,
    @field:Schema(description = "Subject (sub) of the token that submitted the event, else its client id; no personal names")
    val submittedBy: String,
    val source: String?,
    val actor: String?,
    val action: String,
    val policyId: String?,
    val policyVersion: String?,
    val policyHash: String?,
    val fromVersion: String?,
    val toVersion: String?,
    val summary: String?,
    val orderId: UUID?,
    val changeRequestId: UUID?,
    val jobId: UUID?,
    val details: Map<String, Any?>,
    @field:Schema(description = "Submitted fields without a dedicated property")
    val additionalFields: Map<String, Any?>,
    @field:Schema(description = "Whether the event is in the change log (provenance) of the service instance")
    val changeLogStatus: DeviceAuditEventChangeLogStatus,
    @field:Schema(description = "Number of attempts to append the event to the change log so far")
    val changeLogAttempts: Int = 0,
    @field:Schema(description = "Change request the SLM recorded for this event (action LOCAL_CHANGE_APPLIED); null for other events and until it is recorded")
    val changeRequest: DeviceChangeRequestStatus? = null
)

@Schema(description = "State of the change request the SLM recorded for a change of the device")
data class DeviceChangeRequestStatus(
    val id: UUID,
    @field:Schema(description = "State of the change request, e.g. SUCCEEDED for a change already applied")
    val state: String,
    @field:Schema(description = "Review by a person: PENDING until it is confirmed (CONFIRMED) or the change is reverted (REVERTED)")
    val reviewStatus: String?,
    val reviewDueAt: Instant?
)

@Schema(description = "One page of device audit events, newest (occurredAt) first")
data class DeviceAuditEventPage(
    val items: List<StoredDeviceAuditEvent>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int
)
