package org.eclipse.slm.resource_management.features.capabilities.model

import com.fasterxml.jackson.annotation.JsonTypeName

import java.util.*

@JsonTypeName("ClusterCapabilityService")
class ClusterCapabilityService : CapabilityService {

    constructor(
        resourceId: UUID,
        serviceId: UUID,
        capability: Capability,
        memberMapping: MutableMap<UUID, String>,
        status: CapabilityServiceStatus,
        managed: Boolean,
        customMetadata: Map<String, String>
    ) : super(resourceId, serviceId, capability, status, managed, customMetadata) {
        this.memberMapping = memberMapping
    }

    //<NodeID, MemberTypeName>
    var memberMapping: MutableMap<UUID, String>? = null

    fun addMember(resourceId: UUID, clusterMemberType: ClusterMemberType) {
        this.memberMapping!![resourceId] = clusterMemberType.name
    }
}
