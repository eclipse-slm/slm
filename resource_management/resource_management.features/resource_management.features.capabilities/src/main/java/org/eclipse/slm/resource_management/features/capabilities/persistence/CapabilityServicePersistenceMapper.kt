package org.eclipse.slm.resource_management.features.capabilities.persistence

import org.eclipse.slm.resource_management.features.capabilities.exceptions.CapabilityNotFoundException
import org.eclipse.slm.resource_management.features.capabilities.model.DeviceCapabilityService
import org.springframework.stereotype.Component

@Component
class CapabilityServicePersistenceMapper(
    private val capabilityJpaRepository: CapabilityJpaRepository
) {

    fun toEntity(service: DeviceCapabilityService): CapabilityServiceEntity {
        val entity = CapabilityServiceEntity(service.serviceId)
        entity.resourceId = service.resourceId
        entity.capabilityId = service.capability.id
        entity.status = service.status
        entity.managed = service.managed
        entity.port = service.port
        entity.vaultPath = service.vaultPath
        entity.providedServices = service.providedServices
        entity.customMeta = HashMap(service.customMeta)
        entity.serviceClass = CapabilityServiceClass.DEVICE
        return entity
    }

    fun toEntity(service: org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService): CapabilityServiceEntity {
        val entity = CapabilityServiceEntity(service.serviceId)
        entity.resourceId = service.resourceId
        entity.capabilityId = service.capability.id
        entity.status = service.status
        entity.managed = service.managed
        entity.port = service.port
        entity.vaultPath = service.vaultPath
        entity.providedServices = service.providedServices
        entity.customMeta = HashMap(service.customMeta)
        entity.serviceClass = CapabilityServiceClass.CLUSTER
        entity.memberMapping = service.memberMapping?.let { HashMap(it) } ?: HashMap()
        return entity
    }

    fun toClusterDomain(entity: CapabilityServiceEntity): org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService {
        val capabilityId = entity.capabilityId ?: throw CapabilityNotFoundException(entity.id)
        val capability = capabilityJpaRepository.findById(capabilityId)
            .orElseThrow { CapabilityNotFoundException(capabilityId) }
        val service = org.eclipse.slm.resource_management.features.capabilities.model.ClusterCapabilityService(
            entity.resourceId!!,
            entity.id,
            capability,
            entity.memberMapping?.let { HashMap(it) } ?: HashMap(),
            entity.status,
            entity.managed,
            HashMap(entity.customMeta)
        )
        service.port = entity.port
        service.vaultPath = entity.vaultPath
        service.providedServices = entity.providedServices
        return service
    }

    fun toDeviceDomain(entity: CapabilityServiceEntity): DeviceCapabilityService {
        val capabilityId = entity.capabilityId
            ?: throw CapabilityNotFoundException(entity.id)
        val capability = capabilityJpaRepository.findById(capabilityId)
            .orElseThrow { CapabilityNotFoundException(capabilityId) }
        val service = DeviceCapabilityService(
            entity.resourceId!!,
            entity.id,
            capability,
            entity.status,
            entity.managed,
            HashMap(entity.customMeta)
        )
        service.port = entity.port
        service.vaultPath = entity.vaultPath
        service.providedServices = entity.providedServices
        return service
    }
}
