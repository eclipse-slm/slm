package org.eclipse.slm.resource_management.common.location;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LocationJpaRepository extends JpaRepository<Location, UUID> {

    List<Location> findByParentIdAndName(UUID parentId, String name);

    List<Location> findByParentIdIsNullAndName(String name);

    long countByParentId(UUID parentId);
}
