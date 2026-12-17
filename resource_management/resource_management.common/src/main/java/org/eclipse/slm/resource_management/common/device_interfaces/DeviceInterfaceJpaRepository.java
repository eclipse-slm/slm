package org.eclipse.slm.resource_management.common.device_interfaces;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public interface DeviceInterfaceJpaRepository extends JpaRepository<DeviceInterfaceEntity, UUID> {

    List<DeviceInterfaceEntity> findByResourceIdOrderByName(UUID resourceId);

    Optional<DeviceInterfaceEntity> findByResourceIdAndName(UUID resourceId, String name);

    void deleteByResourceId(UUID resourceId);

    @Query("select distinct e.resourceId from DeviceInterfaceEntity e")
    Set<UUID> findAllResourceIds();
}
