package org.eclipse.slm.resource_management.common.resources.search;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Set;
import java.util.UUID;

public interface ResourceSearchDataRepository extends JpaRepository<ResourceSearchData, UUID> {

    /** Resources whose properties were never read. */
    @Query("select r.id from BasicResource r where not exists "
            + "(select 1 from ResourceSearchData d where d.resourceId = r.id)")
    Set<UUID> findResourceIdsWithoutData();

    @Query("select d.resourceId from ResourceSearchData d where not exists "
            + "(select 1 from BasicResource r where r.id = d.resourceId)")
    Set<UUID> findOrphans();
}
