package org.eclipse.slm.service_management.features.service_deployment.impl.provenance

import jakarta.persistence.*
import java.time.Instant
import java.util.UUID

/**
 * Stored change log entry. [payload] is the canonical JSON that was hashed; [hash] = sha256(previousHash + payload).
 * The log is keyed by the service instance id without a foreign key: failed first deployments and undeployed
 * instances have (or no longer have) no row in the instance table.
 */
@Entity
@Table(
    name = "change_log_entry",
    uniqueConstraints = [
        UniqueConstraint(name = "uk_change_log_instance_entry", columnNames = ["service_instance_id", "entry_id"]),
        UniqueConstraint(name = "uk_change_log_instance_seq", columnNames = ["service_instance_id", "sequence_no"])
    ],
    indexes = [Index(name = "idx_change_log_received", columnList = "received_at")]
)
class ChangeLogEntryEntity() {
    @field:Id
    @field:GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @field:Column(name = "service_instance_id", nullable = false)
    lateinit var serviceInstanceId: UUID

    @field:Column(name = "entry_id", nullable = false)
    lateinit var entryId: UUID

    @field:Column(name = "sequence_no", nullable = false)
    var sequence: Long = 0

    @field:Column(name = "received_at", nullable = false)
    lateinit var receivedAt: Instant

    @field:Column(name = "previous_hash", length = 64)
    var previousHash: String? = null

    @field:Column(name = "hash", length = 64, nullable = false)
    lateinit var hash: String

    @field:Column(name = "origin", nullable = false, length = 16)
    var origin: String = "EXTERNAL"

    @field:Column(name = "payload", columnDefinition = "LONGTEXT", nullable = false)
    lateinit var payload: String
}

/** Anchor of a pruned log: the hash chain of the remaining entries continues after [lastPrunedHash]. */
@Entity
@Table(name = "change_log_anchor")
class ChangeLogAnchorEntity() {
    @field:Id
    @field:Column(name = "service_instance_id")
    lateinit var serviceInstanceId: UUID

    @field:Column(name = "last_pruned_sequence", nullable = false)
    var lastPrunedSequence: Long = 0

    @field:Column(name = "last_pruned_hash", length = 64, nullable = false)
    lateinit var lastPrunedHash: String

    @field:Column(name = "pruned_count", nullable = false)
    var prunedCount: Long = 0
}
