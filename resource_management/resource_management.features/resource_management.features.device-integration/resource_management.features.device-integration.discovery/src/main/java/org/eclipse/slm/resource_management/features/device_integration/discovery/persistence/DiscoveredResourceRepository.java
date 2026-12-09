package org.eclipse.slm.resource_management.features.device_integration.discovery.persistence;

import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveredResource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface DiscoveredResourceRepository extends JpaRepository<DiscoveredResource, UUID> {

    List<DiscoveredResource> findByDiscoveryJobId(UUID discoveryJobId);

    List<DiscoveredResource> findByDiscoveryJobIdIn(Collection<UUID> discoveryJobIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DiscoveredResource r where r.discoveryJobId = :discoveryJobId")
    int deleteByDiscoveryJobId(@Param("discoveryJobId") UUID discoveryJobId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DiscoveredResource r where r.resourceId in :resourceIds")
    int deleteByResourceIdIn(@Param("resourceIds") Collection<UUID> resourceIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DiscoveredResource r where r.resultId in :resultIds")
    int deleteByResultIdIn(@Param("resultIds") Collection<UUID> resultIds);
}
