package org.eclipse.slm.service_management.features.service_deployment.api.provenance

import java.time.Instant
import java.util.UUID

/**
 * One entry of the change log (provenance) of a service instance. Generic: every field except
 * [entryId], [occurredAt] and [action] is optional, so that any actor (human, agent, device, policy)
 * and any kind of change can be recorded.
 */
data class ChangeLogEntry @JvmOverloads constructor(
    /** Idempotency key: appending the same entryId twice records the entry only once. */
    val entryId: UUID,
    /** When the change happened (may be earlier than the time it was received, e.g. offline devices). */
    val occurredAt: Instant,
    /** Free-form action name, e.g. DEPLOYED, UPDATED, ROLLED_BACK, LOCAL_CHANGE_APPLIED. */
    val action: String,
    val actor: ChangeLogActor? = null,
    /** Reference to the request that triggered the change (prompt, ticket, ...). */
    val requestRef: String? = null,
    val changeRequestId: UUID? = null,
    val model: ChangeLogModel? = null,
    /** Reference (file, URL) to the diff. */
    val diffRef: String? = null,
    val evidenceRefs: List<ChangeLogEvidence> = emptyList(),
    val approvals: List<ChangeLogApproval> = emptyList(),
    val jobId: String? = null,
    val policy: ChangeLogPolicy? = null,
    val fromVersion: String? = null,
    val toVersion: String? = null,
    val summary: String? = null,
    val details: Map<String, String> = emptyMap(),
    /** The service order that executed the change (it records what was executed). */
    val orderId: UUID? = null
)

enum class ChangeLogActorType { HUMAN, AGENT, DEVICE, POLICY, SYSTEM }

data class ChangeLogActor(val type: ChangeLogActorType, val subject: String, val source: String? = null)

data class ChangeLogModel(val name: String, val version: String? = null, val hash: String? = null)

data class ChangeLogEvidence(val type: String, val status: String? = null, val ref: String? = null, val summary: String? = null)

data class ChangeLogApproval(val approverType: ChangeLogActorType, val approverRef: String, val decidedAt: Instant? = null, val decision: String? = null)

data class ChangeLogPolicy(val id: String, val version: String? = null, val hash: String? = null)
