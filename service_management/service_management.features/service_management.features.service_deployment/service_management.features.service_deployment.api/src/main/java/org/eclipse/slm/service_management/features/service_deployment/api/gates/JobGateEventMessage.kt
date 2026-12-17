package org.eclipse.slm.service_management.features.service_deployment.api.gates

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.eclipse.slm.common.messaging.AbstractEventMessage
import org.eclipse.slm.common.messaging.MessageEventType
import java.io.Serializable
import java.util.*

/**
 * Change of a [GatedServiceJob] (exchange `services`, routing key `gated-job.<eventType>`). [gatedJobId] identifies
 * the job across its events; [changeRequestId] links it to the change request that authorised it.
 */
class JobGateEventMessage @JsonCreator constructor(

    @JsonProperty("gatedJobId") val gatedJobId: UUID?,

    @JsonProperty("jobType") val jobType: GatedJobType?,

    @JsonProperty("resourceId") val resourceId: UUID?,

    @JsonProperty("serviceInstanceId") val serviceInstanceId: UUID?,

    @JsonProperty("changeRequestId") val changeRequestId: UUID?,

    @JsonProperty("requestedBy") val requestedBy: String?,

    /** Why the window was closed (WAITING, TIMEOUT) or why the job was cancelled or failed. */
    @JsonProperty("detail") val detail: String?,

    @JsonProperty("eventType") eventType: JobGateEventType?,

    /** Service order the job started (GATE_OPENED of DEPLOY, UPDATE, ROLLBACK), otherwise null. */
    @JsonProperty("serviceOrderId") val serviceOrderId: UUID? = null

) : AbstractEventMessage<JobGateEventType>(EXCHANGE_NAME, ROUTING_KEY_PREFIX, eventType), Serializable {

    companion object {
        const val EXCHANGE_NAME: String = "services"
        const val ROUTING_KEY_PREFIX: String = "gated-job."
    }
}

enum class JobGateEventType : MessageEventType {
    /** The job waits for the production window. */
    GATE_WAITING,
    /** The window opened, the job was submitted. */
    GATE_OPENED,
    /** The window did not open before the deadline, the job did not start. */
    GATE_TIMEOUT,
    /** The job was cancelled or replaced. */
    GATE_CANCELLED,
    /** The window opened, but submitting the job failed. */
    GATE_FAILED,
    /** The window was skipped (emergency change request), the job was submitted right away. */
    GATE_BYPASSED
}
