package org.eclipse.slm.resource_management.common.resources;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Repository
public interface ResourceJpaRepository extends JpaRepository<BasicResource, UUID> {

    List<BasicResource> findByIdIn(Set<UUID> ids);

    /** The ids among the given ones that belong to an existing resource (one query, no entities loaded). */
    @org.springframework.data.jpa.repository.Query("select r.id from BasicResource r where r.id in :ids")
    Set<UUID> findExistingIds(@org.springframework.data.repository.query.Param("ids") Set<UUID> ids);

    long countByLocationId(UUID locationId);

    /** Whether a resource has this IP address, or this host name (in any case). */
    boolean existsByIpOrHostnameIgnoreCase(String ip, String hostname);
}
