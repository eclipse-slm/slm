package org.eclipse.slm.service_management.features.service_deployment.api.auditevents

import com.fasterxml.jackson.annotation.JsonAnyGetter
import com.fasterxml.jackson.annotation.JsonAnySetter
import io.swagger.v3.oas.annotations.media.Schema

/**
 * An audit event that a device (e.g. a local guard on an edge device) recorded while it acted on its own, possibly
 * offline, and reports later (store-and-forward).
 *
 * All fields are read leniently (as strings / untyped JSON) so that an invalid entry is reported per event instead of
 * failing the whole request. Fields that are not listed here are kept in [additionalFields] and forwarded to the
 * change log as details.
 */
@Schema(
    description = "Audit event reported by a device (store-and-forward). Further fields are accepted and forwarded to the change log as details.",
    additionalProperties = Schema.AdditionalPropertiesValue.TRUE
)
class DeviceAuditEvent {

    @field:Schema(description = "Idempotency key of the event", format = "uuid", requiredMode = Schema.RequiredMode.REQUIRED)
    var eventId: String? = null

    @field:Schema(description = "When the event happened on the device (ISO-8601 with offset, e.g. 2026-12-15T10:15:30Z)",
        format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED)
    var occurredAt: String? = null

    @field:Schema(description = "Component that recorded the event, e.g. edge-guard@<host>", requiredMode = Schema.RequiredMode.REQUIRED)
    var source: String? = null

    @field:Schema(description = "Identity of the agent that made the change (optional; absent means the device itself). Not verified: the actor of the change log entry is the reporting device, this value goes to its details as reportedActor")
    var actor: String? = null

    @field:Schema(description = "Free-form action name, e.g. LOCAL_CHANGE_APPLIED, LOCAL_ROLLBACK, CHANGE_BLOCKED, ESCALATED, POLICY_ACTIVATED, AUTONOMY_LEVEL_CHANGED",
        requiredMode = Schema.RequiredMode.REQUIRED)
    var action: String? = null

    var policyId: String? = null

    var policyVersion: String? = null

    var policyHash: String? = null

    var fromVersion: String? = null

    var toVersion: String? = null

    var summary: String? = null

    @field:Schema(description = "Id of the SLM service order the event refers to (reference only, no content)", format = "uuid")
    var orderId: String? = null

    @field:Schema(description = "Id of the change request the event refers to (reference only, no content)", format = "uuid")
    var changeRequestId: String? = null

    @field:Schema(description = "Id of the job the event refers to (reference only, no content)", format = "uuid")
    var jobId: String? = null

    @field:Schema(
        description = "Free-form details (JSON object)",
        types = ["object", "null"],
        additionalProperties = Schema.AdditionalPropertiesValue.TRUE
    )
    var details: Any? = null

    /** Fields of the event that have no dedicated property. */
    @get:JsonAnyGetter
    @field:Schema(hidden = true)
    val additionalFields: MutableMap<String, Any?> = linkedMapOf()

    @JsonAnySetter
    fun setAdditionalField(name: String, value: Any?) {
        additionalFields[name] = value
    }
}
