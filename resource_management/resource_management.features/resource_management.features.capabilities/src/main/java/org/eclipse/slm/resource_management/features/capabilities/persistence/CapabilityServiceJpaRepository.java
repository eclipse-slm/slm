package org.eclipse.slm.resource_management.features.capabilities.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public interface CapabilityServiceJpaRepository extends JpaRepository<CapabilityServiceEntity, UUID> {

    List<CapabilityServiceEntity> findByResourceId(UUID resourceId);

    interface ServiceOfResource {
        UUID getId();
        UUID getResourceId();
    }

    @Query("SELECT cs.id AS id, cs.resourceId AS resourceId FROM CapabilityServiceEntity cs WHERE cs.resourceId IN :resourceIds")
    List<ServiceOfResource> findIdsByResourceIdIn(@Param("resourceIds") Collection<UUID> resourceIds);

    List<CapabilityServiceEntity> findByServiceClass(CapabilityServiceClass serviceClass);

    List<CapabilityServiceEntity> findByIdIn(Set<UUID> ids);

    List<CapabilityServiceEntity> findByProvidedServicesIsNotNull();

    Optional<CapabilityServiceEntity> findByResourceIdAndCapabilityId(UUID resourceId, UUID capabilityId);

    @Query("SELECT cs FROM CapabilityServiceEntity cs, " +
           "org.eclipse.slm.resource_management.features.capabilities.model.Capability c " +
           "WHERE cs.capabilityId = c.id AND c.capabilityClass = :capabilityClass")
    List<CapabilityServiceEntity> findByCapabilityClass(@Param("capabilityClass") String capabilityClass);
}
