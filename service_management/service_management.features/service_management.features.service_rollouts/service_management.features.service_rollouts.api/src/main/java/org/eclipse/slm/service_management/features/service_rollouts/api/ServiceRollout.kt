package org.eclipse.slm.service_management.features.service_rollouts.api

import com.fasterxml.jackson.annotation.JsonIgnore
import jakarta.persistence.*
import org.eclipse.slm.common.model.AbstractBaseEntityUuid
import java.util.*

/**
 * Update or rollback of many service instances of one service offering in one operation (fleet update / rollback).
 * The instances are the [targets]; they are changed one by one with the per-instance update / rollback of the service
 * management, at most [maxParallel] at a time, and the rollout pauses when [maxFailures] targets failed.
 */
@Entity
@Table(name = "service_rollout")
class ServiceRollout(id: UUID? = null) : AbstractBaseEntityUuid(id) {

    @Column(length = 36, nullable = false)
    var serviceOfferingId: UUID? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var mode: ServiceRolloutMode = ServiceRolloutMode.UPDATE_TO_VERSION

    /** Target version for [ServiceRolloutMode.UPDATE_TO_VERSION] and [ServiceRolloutMode.ROLLBACK_TO_VERSION]. */
    @Column(length = 36)
    var targetServiceOfferingVersionId: UUID? = null

    /** True if the targets were selected as all instances of the offering (optionally filtered by version). */
    var allInstances: Boolean = false

    /** Selection filter: only instances that ran on this version when the rollout was created. */
    @Column(length = 36)
    var currentServiceOfferingVersionId: UUID? = null

    var maxParallel: Int = 1

    /** The rollout pauses once this many targets failed (since the last resume). */
    var maxFailures: Int = 1

    /** Failed targets when the rollout was last resumed; only failures after that count towards [maxFailures]. */
    var failureBaseline: Int = 0

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var state: ServiceRolloutState = ServiceRolloutState.PENDING

    /** Why the rollout is in its state (e.g. why it was paused). */
    @Column(length = 1000)
    var stateMessage: String? = null

    /** Keycloak id of the user who created the rollout; the rollout runs on their behalf. */
    var createdBy: String? = null

    var created: Date = Calendar.getInstance().time

    var started: Date? = null

    var finished: Date? = null

    /** Free text recorded with the rollout and passed as reason to rollbacks. */
    @Column(length = 1000)
    var reason: String? = null

    @OneToMany(cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "rollout_id")
    @OrderBy("position ASC")
    var targets: MutableList<ServiceRolloutTarget> = mutableListOf()

    @JsonIgnore
    fun getTarget(targetId: UUID): ServiceRolloutTarget =
        targets.first { it.id == targetId }

    @JsonIgnore
    fun countTargets(state: ServiceRolloutTargetState): Int = targets.count { it.state == state }
}
