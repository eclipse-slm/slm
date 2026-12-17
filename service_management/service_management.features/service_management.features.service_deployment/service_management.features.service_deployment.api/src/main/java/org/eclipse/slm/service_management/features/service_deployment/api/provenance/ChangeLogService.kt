package org.eclipse.slm.service_management.features.service_deployment.api.provenance

import java.time.Instant
import java.util.UUID

/** A stored change log entry: the submitted entry plus what the SLM adds. */
data class StoredChangeLogEntry(
    val sequence: Long,
    val receivedAt: Instant,
    /** SHA-256 over the previous entry hash and this entry's canonical content (hash chain). */
    val hash: String,
    val previousHash: String?,
    val entry: ChangeLogEntry,
    /** SLM = written by the SLM itself (job end, retention); EXTERNAL = submitted through [ChangeLogService.append]. */
    val origin: String = "EXTERNAL"
)

data class ChangeLogEntryResult(val entryId: UUID, val duplicate: Boolean, val sequence: Long)

/**
 * Append-only change log (provenance) per service instance, an integrity check against accidental corruption and
 * naive edits, not a tamper-proof store: whoever can write to the database can recompute the chain. Entries are hash-chained, are mirrored into the
 * Change-Log submodel of the AAS of the service instance, and can never be changed or deleted via this API.
 */
interface ChangeLogService {
    /**
     * Appends an entry submitted by another module or a device; idempotent over [ChangeLogEntry.entryId] (per
     * instance). The actions of the SLM itself (DEPLOY, UPDATE, UNDEPLOY, ROLLBACK, LOG_PRUNED) are reserved and
     * rejected with an [IllegalArgumentException].
     */
    fun append(serviceInstanceId: UUID, entry: ChangeLogEntry): ChangeLogEntryResult

    fun getEntries(serviceInstanceId: UUID): List<StoredChangeLogEntry>

    /** Recomputes the hash chain; false if an entry was changed or removed from the middle. */
    fun verify(serviceInstanceId: UUID): Boolean
}
