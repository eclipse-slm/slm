package org.eclipse.slm.resource_management.features.production_windows

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * Entry of the append-only audit log of the production windows: who changed a profile ([ProductionWindowProfile]) or the
 * profile of a resource ([ProductionWindowAssignment]), and what. Written in the same transaction as the change.
 */
@Entity
@Table(name = "production_window_audit", indexes = [
    Index(name = "idx_production_window_audit_occurred_at", columnList = "occurredAt"),
    Index(name = "idx_production_window_audit_resource", columnList = "resourceId"),
    Index(name = "idx_production_window_audit_profile", columnList = "profileId")
])
class ProductionWindowAuditEntry(

    @Id
    @Column(length = 36)
    val id: UUID = UUID.randomUUID(),

    @Column(nullable = false)
    val occurredAt: Instant = Instant.now(),

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val action: ProductionWindowAuditAction = ProductionWindowAuditAction.PROFILE_UPDATED,

    /** Subject of the caller. */
    @Column(nullable = false)
    val actor: String = "",

    /** User name of the caller at that time, if known. */
    val actorName: String? = null,

    /** The changed profile; for an assignment the new profile, for a removed assignment the previous one. */
    @Column(length = 36, nullable = false)
    val profileId: UUID? = null,

    /** The resource whose assignment changed, null for a change of a profile. */
    @Column(length = 36)
    val resourceId: UUID? = null,

    /** The settings that changed, with their old and new values. */
    @Column(columnDefinition = "LONGTEXT")
    val details: String? = null

)

enum class ProductionWindowAuditAction {
    PROFILE_CREATED,
    PROFILE_UPDATED,
    PROFILE_DELETED,
    /** A resource got a profile, or another one than before. */
    PROFILE_ASSIGNED,
    /** The production window of a resource was removed: its jobs no longer wait. */
    PROFILE_UNASSIGNED
}
