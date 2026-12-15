package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import org.eclipse.slm.service_management.features.service_deployment.api.auditevents.DeviceAuditEventChangeLogStatus
import java.time.Instant
import java.util.UUID

/** A device audit event as stored in the Service Management database. The event id is the primary key (idempotency). */
@Entity
@Table(
    name = "device_audit_event",
    indexes = [Index(name = "idx_device_audit_event_instance_occurred", columnList = "service_instance_id, occurred_at")]
)
class DeviceAuditEventEntity(eventId: UUID? = null) {

    constructor() : this(null)

    @field:Id
    @field:Column(name = "event_id", length = 36, unique = true, nullable = false)
    var eventId: UUID = eventId ?: UUID.randomUUID()

    @field:Column(name = "service_instance_id", length = 36, nullable = false)
    var serviceInstanceId: UUID? = null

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
