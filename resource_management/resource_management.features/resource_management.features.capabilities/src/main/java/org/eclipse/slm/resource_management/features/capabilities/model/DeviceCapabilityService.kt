package org.eclipse.slm.resource_management.features.capabilities.model

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonTypeName
import java.util.*

@JsonTypeName("DeviceCapabilityService")
class DeviceCapabilityService(
    @JsonProperty("resourceId") resourceId: UUID,
    @JsonProperty("serviceId") serviceId: UUID,
    @JsonProperty("capability") capability: Capability,
    @JsonProperty("status") status: CapabilityServiceStatus,
    @JsonProperty("managed") managed: Boolean,
    @JsonProperty("customMeta") customMeta: Map<String, String>,
) : CapabilityService(resourceId, serviceId, capability, status, managed, customMeta)
