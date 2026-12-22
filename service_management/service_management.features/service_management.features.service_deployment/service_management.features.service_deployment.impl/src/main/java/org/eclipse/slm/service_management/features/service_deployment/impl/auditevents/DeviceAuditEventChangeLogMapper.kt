package org.eclipse.slm.service_management.features.service_deployment.impl.auditevents

import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActor
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogActorType
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogEntry
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.ChangeLogPolicy
import tools.jackson.databind.json.JsonMapper
import java.time.temporal.ChronoUnit

/**
 * Maps a STORED device audit event to an entry of the change log (provenance) of its service instance. The entry is
 * built only from what is stored (never from a resent payload), so a retried append is identical to the first one;
 * the change log treats the same entryId with other content as a conflict.
 *
 * - entryId = UUIDv5(namespace = serviceInstanceId, name = eventId) ([DeviceAuditEventIds]), so event ids of different
 *   instances never collide; the event id of the device goes to details [DETAIL_DEVICE_EVENT_ID]
 * - occurredAt = occurredAt (milliseconds), action = action (receivedAt is set by the change log)
 * - actor = DEVICE with subject = submittedBy (token subject / client id) and source = source: who reported the event is
 *   the only identity the SLM verified. The actor the event names (e.g. an agent on the device) is a claim of the
 *   device and goes to details [DETAIL_REPORTED_ACTOR]
 * - references by id, no content: orderId, changeRequestId and jobId map to the fields of the same name;
 *   requestRef stays unset
 * - policy = (policyId, policyVersion, policyHash) if policyId is set; without policyId, policyVersion and policyHash
 *   go to details
 * - details = the details of the event, plus its fields without a dedicated property (details win on equal keys),
 *   plus [DETAIL_SUBMITTED_BY], [DETAIL_REPORTED_ACTOR], [DETAIL_DEVICE_EVENT_ID] and [DETAIL_ORIGIN] =
 *   [ORIGIN_DEVICE_REPORT] (always set by the SLM, override submitted values). Values that are not strings are
 *   written as JSON, because change log details are strings.
 */
object DeviceAuditEventChangeLogMapper {

    const val DETAIL_SUBMITTED_BY = "submittedBy"
    const val DETAIL_REPORTED_ACTOR = "reportedActor"
    const val DETAIL_DEVICE_EVENT_ID = "deviceEventId"
    const val DETAIL_ORIGIN = "origin"
    const val ORIGIN_DEVICE_REPORT = "DEVICE_REPORT"

    private val jsonMapper: JsonMapper = JsonMapper.builder().build()

    /**
     * @param details          the stored details of the event (parsed from [DeviceAuditEventEntity.details])
     * @param additionalFields the stored additional fields (parsed from [DeviceAuditEventEntity.additionalFields])
     */
    @JvmStatic
    fun toChangeLogEntry(
        event: DeviceAuditEventEntity,
        details: Map<String, Any?>,
        additionalFields: Map<String, Any?>
    ): ChangeLogEntry {
        val submittedBy = event.submittedBy!!
        val actor = ChangeLogActor(type = ChangeLogActorType.DEVICE, subject = submittedBy, source = event.source)

        val entryDetails = linkedMapOf<String, String>()
        details.forEach { (key, value) -> toDetailValue(value)?.let { entryDetails[key] = it } }
        additionalFields.forEach { (key, value) ->
            if (!entryDetails.containsKey(key)) toDetailValue(value)?.let { entryDetails[key] = it }
        }

        val policy = event.policyId?.let { ChangeLogPolicy(id = it, version = event.policyVersion, hash = event.policyHash) }
        if (policy == null) {
            event.policyVersion?.let { entryDetails.putIfAbsent("policyVersion", it) }
            event.policyHash?.let { entryDetails.putIfAbsent("policyHash", it) }
        }
        entryDetails[DETAIL_SUBMITTED_BY] = submittedBy
        entryDetails.remove(DETAIL_REPORTED_ACTOR)
        event.actor?.let { entryDetails[DETAIL_REPORTED_ACTOR] = it }
        entryDetails[DETAIL_DEVICE_EVENT_ID] = event.eventId!!.toString()
        entryDetails[DETAIL_ORIGIN] = ORIGIN_DEVICE_REPORT

        return ChangeLogEntry(
            entryId = event.changeLogEntryId!!,
            occurredAt = event.occurredAt!!.truncatedTo(ChronoUnit.MILLIS),
            action = event.action!!,
            actor = actor,
            changeRequestId = event.changeRequestId,
            jobId = event.jobId?.toString(),
            policy = policy,
            fromVersion = event.fromVersion,
            toVersion = event.toVersion,
            summary = event.summary,
            details = entryDetails,
            orderId = event.orderId
        )
    }

    private fun toDetailValue(value: Any?): String? = when (value) {
        null -> null
        is String -> value
        is Number, is Boolean -> value.toString()
        else -> jsonMapper.writeValueAsString(value)
    }
}
