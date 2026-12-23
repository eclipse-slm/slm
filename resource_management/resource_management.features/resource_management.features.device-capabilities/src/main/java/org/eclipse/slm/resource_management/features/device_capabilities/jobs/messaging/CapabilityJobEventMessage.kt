package org.eclipse.slm.resource_management.features.device_capabilities.jobs.messaging

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.eclipse.slm.resource_management.features.device_capabilities.jobs.CapabilityJobDTO
import java.io.Serializable

class CapabilityJobEventMessage @JsonCreator constructor(

    @field:JsonProperty("capabilityJob") val capabilityJob: CapabilityJobDTO?,

    @field:JsonProperty("ownerGroups") val ownerGroups: Set<String>? = null

) :
    org.eclipse.slm.common.messaging.AbstractEventMessage<CapabilityJobEventType>(EXCHANGE_NAME, ROUTING_KEY_PREFIX, CapabilityJobEventType.CHANGED), Serializable {

    companion object {
        const val EXCHANGE_NAME: String = "resources"
        const val ROUTING_KEY_PREFIX: String = "capability-job."
    }

}
