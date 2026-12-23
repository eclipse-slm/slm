package org.eclipse.slm.resource_management.features.device_integration.discovery.persistence;

import org.eclipse.slm.resource_management.features.device_integration.discovery.model.IgnoredDiscoveredResource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface IgnoredDiscoveredResourceRepository extends JpaRepository<IgnoredDiscoveredResource, UUID> {
}
