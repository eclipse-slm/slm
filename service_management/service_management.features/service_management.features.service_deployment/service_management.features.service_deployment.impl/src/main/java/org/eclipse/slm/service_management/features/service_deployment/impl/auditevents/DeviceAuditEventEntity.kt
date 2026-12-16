package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus
import java.time.Instant
import java.util.UUID

/**
 * A device audit event as stored in the Service Management database. Event ids are unique per service instance
 * (idempotency); the primary key is the id of the change log entry of the event, UUIDv5(serviceInstanceId, eventId)
 * ([DeviceAuditEventIds]).
 */
@Entity
@Table(
    name = "device_audit_event",
    uniqueConstraints = [
        UniqueConstraint(name = "uk_device_audit_event_instance_event", columnNames = ["service_instance_id", "event_id"])
    ],
    indexes = [
        Index(name = "idx_device_audit_event_instance_occurred", columnList = "service_instance_id, occurred_at"),
        Index(name = "idx_device_audit_event_change_log_status", columnList = "change_log_status, received_at")
    ]
)
class DeviceAuditEventEntity() {

    constructor(serviceInstanceId: UUID, eventId: UUID) : this() {
        this.serviceInstanceId = serviceInstanceId
        this.eventId = eventId
        this.changeLogEntryId = DeviceAuditEventIds.changeLogEntryId(serviceInstanceId, eventId)
    }

    /** UUIDv5(serviceInstanceId, eventId), also the entryId of the change log entry. */
    @field:Id
    @field:Column(name = "change_log_entry_id", length = 36, nullable = false)
    var changeLogEntryId: UUID? = null

    @field:Column(name = "service_instance_id", length = 36, nullable = false)
    var serviceInstanceId: UUID? = null

    @field:Column(name = "event_id", length = 36, nullable = false)
    var eventId: UUID? = null

    @field:Column(name = "occurred_at", nullable = false)
    var occurredAt: Instant? = null

    @field:Column(name = "received_at", nullable = false)
    var receivedAt: Instant? = null

    @field:Column(name = "submitted_by", nullable = false)
    var submittedBy: String? = null

    @field:Column(name = "source")
    var source: String? = null

    @field:Column(name = "actor")
    var actor: String? = null

    @field:Column(name = "action", nullable = false)
    var action: String? = null

    @field:Column(name = "policy_id")
    var policyId: String? = null

    @field:Column(name = "policy_version")
    var policyVersion: String? = null

    @field:Column(name = "policy_hash")
    var policyHash: String? = null

    @field:Column(name = "from_version")
    var fromVersion: String? = null

    @field:Column(name = "to_version")
    var toVersion: String? = null

    @field:Column(name = "summary", columnDefinition = "TEXT")
    var summary: String? = null

    /** References to the order, change request and job (ids only, no content). */
    @field:Column(name = "order_id", length = 36)
    var orderId: UUID? = null

    @field:Column(name = "change_request_id", length = 36)
    var changeRequestId: UUID? = null

    @field:Column(name = "job_id", length = 36)
    var jobId: UUID? = null

    /** details as JSON object. */
    @field:Column(name = "details", columnDefinition = "LONGTEXT")
    var details: String? = null

    /** Submitted fields without a dedicated column, as JSON object. */
    @field:Column(name = "additional_fields", columnDefinition = "LONGTEXT")
    var additionalFields: String? = null

    /** SHA-256 over the canonical JSON of the submitted event, to detect a reused eventId with other content. */
    @field:Column(name = "content_hash", length = 64, nullable = false)
    var contentHash: String? = null

    @field:Enumerated(EnumType.STRING)
    @field:Column(name = "change_log_status", length = 16, nullable = false)
    var changeLogStatus: DeviceAuditEventChangeLogStatus = DeviceAuditEventChangeLogStatus.PENDING
}
