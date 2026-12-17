package org.eclipse.slm.service_management.features.service_deployment.api.events

import java.time.Instant
import java.util.UUID

enum class ServiceOperationType { DEPLOY, UPDATE, UNDEPLOY, ROLLBACK }

/**
 * Spring application event, published after a service operation (deploy, update, undeploy) was completed from the
 * final event of its ansible job, i.e. after the completion logic of the handlers ran. [ansibleJobId] is the id
 * under which the job was submitted. [rollback] is true for an update that was started as a rollback.
 * [changeRequestId] is the change request that authorised the job (null for jobs outside a change request).
 */
data class ServiceOperationFinishedEvent(
    val operationType: ServiceOperationType,
    val serviceInstanceId: UUID,
    val ansibleJobId: String?,
    val succeeded: Boolean,
    val finishedAt: Instant = Instant.now(),
    val userUuid: String? = null,
    val changeRequestId: UUID? = null
)
