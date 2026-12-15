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
    val entry: ChangeLogEntry
)

data class ChangeLogEntryResult(val entryId: UUID, val duplicate: Boolean, val sequence: Long)

/**
 * Append-only change log (provenance) per service instance. Entries are hash-chained, are mirrored into the
 * Change-Log submodel of the AAS of the service instance, and can never be changed or deleted via this API.
 */
interface ChangeLogService {
    /** Appends the entry; idempotent over [ChangeLogEntry.entryId]. */
    fun append(serviceInstanceId: UUID, entry: ChangeLogEntry): ChangeLogEntryResult

    fun getEntries(serviceInstanceId: UUID): List<StoredChangeLogEntry>

    /** Recomputes the hash chain; false if an entry was manipulated. */
    fun verify(serviceInstanceId: UUID): Boolean
}
