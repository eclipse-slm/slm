package org.eclipse.slm.service_management.features.service_rollouts.api

import jakarta.persistence.*
import org.eclipse.slm.common.model.AbstractBaseEntityUuid
import java.util.*

/** One service instance of a [ServiceRollout]. */
@Entity
@Table(name = "service_rollout_target")
class ServiceRolloutTarget(id: UUID? = null) : AbstractBaseEntityUuid(id) {

    /** Order in which the targets are started. */
    var position: Int = 0

    @Column(length = 36, nullable = false)
    var serviceInstanceId: UUID? = null

    /** Resource (device or cluster) the instance runs on, for display. */
    @Column(length = 36)
    var resourceId: UUID? = null

    @Column(length = 36)
    var fromServiceOfferingVersionId: UUID? = null

    var fromVersion: String? = null

    /** Version the instance is changed to; resolved again right before the target starts. */
    @Column(length = 36)
    var toServiceOfferingVersionId: UUID? = null

    var toVersion: String? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var state: ServiceRolloutTargetState = ServiceRolloutTargetState.PENDING

    /** Service order of the update / rollback (see the instance history); null until the job was linked. */
    @Column(length = 36)
    var serviceOrderId: UUID? = null

    @Column(length = 36)
    var ansibleJobId: UUID? = null

    /** Job that waits for the production window of the resource (state [ServiceRolloutTargetState.WAITING]). */
    @Column(length = 36)
    var gatedJobId: UUID? = null

    @Column(length = 1000)
    var message: String? = null

    var startedAt: Date? = null

    /** Last time the job of a running target was seen as running (base of the lost-result timeout). */
    var lastSeenRunningAt: Date? = null

    var finishedAt: Date? = null
}
