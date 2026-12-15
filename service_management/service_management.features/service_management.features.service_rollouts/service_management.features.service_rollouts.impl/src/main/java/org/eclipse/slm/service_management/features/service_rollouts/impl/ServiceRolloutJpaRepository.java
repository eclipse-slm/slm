package org.eclipse.slm.service_management.features.service_rollouts.impl;

import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRollout;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutState;
import org.eclipse.slm.service_management.features.service_rollouts.api.ServiceRolloutTargetState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface ServiceRolloutJpaRepository extends JpaRepository<ServiceRollout, UUID> {

    List<ServiceRollout> findByStateIn(Collection<ServiceRolloutState> states);

    List<ServiceRollout> findAllByOrderByCreatedDesc();

    List<ServiceRollout> findByCreatedByOrderByCreatedDesc(String createdBy);

    /** Rollouts in {@code state} with at least one target in {@code targetState} (e.g. cancelled with running targets). */
    @Query("select distinct r from ServiceRollout r join r.targets t where r.state = :state and t.state = :targetState")
    List<ServiceRollout> findByStateWithTargetInState(@Param("state") ServiceRolloutState state,
                                                      @Param("targetState") ServiceRolloutTargetState targetState);

    /** Ids of the service instances that are an open target of a rollout in one of {@code states}. */
    @Query("select t.serviceInstanceId from ServiceRollout r join r.targets t "
            + "where r.state in :states and t.state in :targetStates")
    List<UUID> findServiceInstanceIdsOfTargets(@Param("states") Collection<ServiceRolloutState> states,
                                               @Param("targetStates") Collection<ServiceRolloutTargetState> targetStates);
}
