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

    /**
     * Keycloak id of the user who created the rollout. Their access to the target instances is checked when the
     * rollout is planned; the targets then run as the SLM itself (role slm-system) and are recorded on behalf of them.
     */
    var createdBy: String? = null

    /**
     * The change request of the rollout (one for all targets, action ROLLOUT): what was asked for and approved. The
     * service orders of the targets reference it.
     */
    @Column(length = 36)
    var changeRequestId: UUID? = null

    var created: Date = Calendar.getInstance().time

    var started: Date? = null

    var finished: Date? = null

    /** Since when the rollout is paused; null if it is not paused. */
    var pausedAt: Date? = null

    /** Free text recorded with the rollout and passed to the updates / rollbacks (instance history: "Rollout <id>: <reason>"). */
    @Column(length = 1000)
    var reason: String? = null

    @OneToMany(cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "rollout_id")
    @OrderBy("position ASC")
    var targets: MutableList<ServiceRolloutTarget> = mutableListOf()

    /**
     * Targets not included in this response because the user has no access to their service instances (users who see
     * the rollout only through some of its targets). Not stored.
     */
    @jakarta.persistence.Transient
    var hiddenTargets: Int = 0

    /** Whether the user of the request may pause and cancel the rollout (creator, admins). Not stored. */
    @jakarta.persistence.Transient
    var canControl: Boolean = false

    /** Whether the user of the request may resume the rollout (creator, admins; same as [canControl]). Not stored. */
    @jakarta.persistence.Transient
    var canResume: Boolean = false

    /** Pauses the rollout (no new targets are started) with the reason in [stateMessage]. */
    fun pause(message: String?, now: Date) {
        state = ServiceRolloutState.PAUSED
        stateMessage = message
        pausedAt = now
    }

    /**
     * Copy for a user who may only see some targets: the same rollout with [visibleTargets] only (and [hiddenTargets]
     * set). Not attached to the persistence context, never stored.
     */
    fun restrictedTo(visibleTargets: List<ServiceRolloutTarget>): ServiceRollout {
        val copy = ServiceRollout(id)
        copy.serviceOfferingId = serviceOfferingId
        copy.mode = mode
        copy.targetServiceOfferingVersionId = targetServiceOfferingVersionId
        copy.allInstances = allInstances
        copy.currentServiceOfferingVersionId = currentServiceOfferingVersionId
        copy.maxParallel = maxParallel
        copy.maxFailures = maxFailures
        copy.failureBaseline = failureBaseline
        copy.state = state
        copy.stateMessage = stateMessage
        copy.createdBy = createdBy
        copy.changeRequestId = changeRequestId
        copy.created = created
        copy.started = started
        copy.finished = finished
        copy.pausedAt = pausedAt
        copy.reason = reason
        copy.targets = visibleTargets.toMutableList()
        copy.hiddenTargets = targets.size - visibleTargets.size
        return copy
    }

    @JsonIgnore
    fun getTarget(targetId: UUID): ServiceRolloutTarget =
        targets.first { it.id == targetId }

    @JsonIgnore
    fun countTargets(state: ServiceRolloutTargetState): Int = targets.count { it.state == state }

    /** Targets that are running or wait for the production window (they count towards [maxParallel]). */
    @JsonIgnore
    fun countStartedTargets(): Int = targets.count { it.state.isStarted }
}
