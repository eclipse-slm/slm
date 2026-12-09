package org.eclipse.slm.resource_management.features.device_capabilities.jobs;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface CapabilityJobJpaRepository extends JpaRepository<CapabilityJob, UUID> {

        List<CapabilityJob> findByResourceId(UUID resourceId);

        List<CapabilityJob> findByResourceIdAndCapabilityId(UUID resourceId, UUID capabilityId);

        /** Jobs in one of {@code states}, with their state transitions loaded in the same query. */
        @Query("select distinct j from CapabilityJob j left join fetch j.stateTransitions where j.state in :states")
        List<CapabilityJob> findByStateIn(@Param("states") Collection<CapabilityJobState> states);

        /**
         * Sets the ansible job id without version check and without touching other columns, so a concurrent state
         * transition is neither overwritten nor fails.
         *
         * @return the number of updated jobs (0 if the job does not exist anymore)
         */
        @Modifying
        @Transactional
        @Query("update CapabilityJob j set j.ansibleJobId = :ansibleJobId where j.id = :id")
        int updateAnsibleJobId(@Param("id") UUID id, @Param("ansibleJobId") UUID ansibleJobId);

}
