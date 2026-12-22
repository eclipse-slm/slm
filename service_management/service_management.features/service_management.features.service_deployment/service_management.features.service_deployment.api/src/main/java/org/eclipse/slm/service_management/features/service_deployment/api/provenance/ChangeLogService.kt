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
     * instance). The actions of the SLM itself (DEPLOY, UPDATE, UNDEPLOY, ROLLBACK, VERIFICATION, LOG_PRUNED,
     * ACCESS_CHANGED) are reserved and rejected (whatever their letter case or separators) with a ChangeLogReservedActionException, an instance the SLM does not know with a ChangeLogUnknownInstanceException (both runtime exceptions of the implementation).
     */
    fun append(serviceInstanceId: UUID, entry: ChangeLogEntry): ChangeLogEntryResult

    /** The complete log. Only for small logs and tests; everything that serves a request pages ([getPage], [getLatest]). */
    fun getEntries(serviceInstanceId: UUID): List<StoredChangeLogEntry>

    /** Up to [limit] entries with a sequence greater than [afterSequence], oldest first. */
    fun getPage(serviceInstanceId: UUID, afterSequence: Long, limit: Int): List<StoredChangeLogEntry>

    /** Up to [limit] entries, newest first, only those with a sequence smaller than [beforeSequence] (null = from the head). */
    fun getLatest(serviceInstanceId: UUID, beforeSequence: Long?, limit: Int): List<StoredChangeLogEntry>

    /** Number of entries currently stored (pruned entries are not counted). */
    fun count(serviceInstanceId: UUID): Long

    /** Recomputes the hash chain; false if an entry was changed or removed from the middle. */
    fun verify(serviceInstanceId: UUID): Boolean
}
