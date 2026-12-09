package org.eclipse.slm.resource_management.features.cluster_capabilities.model

import org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService

import org.eclipse.slm.resource_management.features.capabilities.model.ClusterMemberType
import java.util.*

class Cluster {
    var id: UUID = UUID.fromString("00000000-0000-0000-0000-000000000000")
    var name: String? = ""
    var clusterType: String = ""
    var clusterMemberTypes: List<ClusterMemberType> = emptyList()
    var memberResourceIds: List<UUID> = emptyList()
    var memberMapping: Map<UUID, String> = emptyMap()
    var metaData: Map<String, String>? = emptyMap()
    var capabilityService: ClusterCapabilityService? = null
    var managed: Boolean = false

    constructor(clusterCapabilityService: ClusterCapabilityService, memberResourceIds: List<UUID>, metaData: Map<String, String>) {
        this.id = clusterCapabilityService.serviceId
        this.name = clusterCapabilityService.serviceName
        this.clusterType = clusterCapabilityService.capability.name
        this.memberMapping = clusterCapabilityService.memberMapping ?: emptyMap()
        this.clusterMemberTypes = clusterCapabilityService.capability.clusterMemberTypes
        this.memberResourceIds = memberResourceIds
        this.managed = clusterCapabilityService.managed
        this.capabilityService = clusterCapabilityService
        this.metaData = clusterCapabilityService.meta + metaData
    }

    constructor()
}
