package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActor
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogPolicy
import tools.jackson.databind.json.JsonMapper

/**
 * Maps a device audit event to an entry of the change log (provenance) of the service instance.
 *
 * - entryId = eventId, occurredAt = occurredAt, action = action (receivedAt is set by the change log itself)
 * - actor = AGENT with subject = actor if the event names an actor, else DEVICE with subject = the authenticated
 *   principal; source = source in both cases
 * - policy = (policyId, policyVersion, policyHash) if policyId is set; without policyId, policyVersion and policyHash
 *   go to details
 * - details = the details of the event, plus its fields without a dedicated property (details win on equal keys),
 *   plus [DETAIL_SUBMITTED_BY] (always set by the SLM, overrides a submitted value). Values that are not strings are
 *   written as JSON, because change log details are strings.
 */
object DeviceAuditEventChangeLogMapper {

    const val DETAIL_SUBMITTED_BY = "submittedBy"

    private val jsonMapper: JsonMapper = JsonMapper.builder().build()

    @JvmStatic
    fun toChangeLogEntry(event: ValidatedDeviceAuditEvent, submittedBy: String): ChangeLogEntry {
        val actor = if (event.actor != null) {
            ChangeLogActor(type = ChangeLogActorType.AGENT, subject = event.actor, source = event.source)
        } else {
            ChangeLogActor(type = ChangeLogActorType.DEVICE, subject = submittedBy, source = event.source)
        }

        val details = linkedMapOf<String, String>()
        event.details.forEach { (key, value) -> toDetailValue(value)?.let { details[key] = it } }
        event.additionalFields.forEach { (key, value) ->
            if (!details.containsKey(key)) toDetailValue(value)?.let { details[key] = it }
        }

        val policy = event.policyId?.let { ChangeLogPolicy(id = it, version = event.policyVersion, hash = event.policyHash) }
        if (policy == null) {
            event.policyVersion?.let { details.putIfAbsent("policyVersion", it) }
            event.policyHash?.let { details.putIfAbsent("policyHash", it) }
        }
        details[DETAIL_SUBMITTED_BY] = submittedBy

        return ChangeLogEntry(
            entryId = event.eventId,
            occurredAt = event.occurredAt,
            action = event.action,
            actor = actor,
            policy = policy,
            fromVersion = event.fromVersion,
            toVersion = event.toVersion,
            summary = event.summary,
            details = details
        )
    }

    private fun toDetailValue(value: Any?): String? = when (value) {
        null -> null
        is String -> value
        is Number, is Boolean -> value.toString()
        else -> jsonMapper.writeValueAsString(value)
    }
}
