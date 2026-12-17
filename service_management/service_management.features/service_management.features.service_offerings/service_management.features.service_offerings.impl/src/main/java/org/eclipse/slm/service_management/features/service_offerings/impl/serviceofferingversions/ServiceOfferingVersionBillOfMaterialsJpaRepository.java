package org.eclipse.slm.service_management.features.service_offerings.impl.serviceofferingversions;

import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersionBillOfMaterials;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Bills of materials of service offering versions, by version id */
@Repository
public interface ServiceOfferingVersionBillOfMaterialsJpaRepository
        extends JpaRepository<ServiceOfferingVersionBillOfMaterials, UUID> {

    /** The ids of the given versions that have a bill of materials (without loading the documents) */
    @Query("select b.serviceOfferingVersionId from ServiceOfferingVersionBillOfMaterials b"
            + " where b.serviceOfferingVersionId in :ids")
    Set<UUID> findServiceOfferingVersionIdsIn(@Param("ids") Collection<UUID> serviceOfferingVersionIds);

    /** The ids of all versions that have a bill of materials (without loading the documents) */
    @Query("select b.serviceOfferingVersionId from ServiceOfferingVersionBillOfMaterials b")
    Set<UUID> findAllServiceOfferingVersionIds();

    /** The document of a version, if it has one */
    @Query("select b.content from ServiceOfferingVersionBillOfMaterials b where b.serviceOfferingVersionId = :id")
    Optional<String> findContentByServiceOfferingVersionId(@Param("id") UUID serviceOfferingVersionId);
}
