package org.eclipse.slm.resource_management.features.capabilities.model

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonTypeName

import java.util.*

@JsonTypeName("ClusterCapabilityService")
class ClusterCapabilityService : CapabilityService {

    constructor(
        @JsonProperty("resourceId") resourceId: UUID,
        @JsonProperty("serviceId") serviceId: UUID,
        @JsonProperty("capability") capability: Capability,
        @JsonProperty("memberMapping") memberMapping: MutableMap<UUID, String>,
        @JsonProperty("status") status: CapabilityServiceStatus,
        @JsonProperty("managed") managed: Boolean,
        @JsonProperty("customMeta") customMeta: Map<String, String>
    ) : super(resourceId, serviceId, capability, status, managed, customMeta) {
        this.memberMapping = memberMapping
    }

    //<NodeID, MemberTypeName>
    var memberMapping: MutableMap<UUID, String>? = null

    fun addMember(resourceId: UUID, clusterMemberType: ClusterMemberType) {
        this.memberMapping!![resourceId] = clusterMemberType.name
    }
}
