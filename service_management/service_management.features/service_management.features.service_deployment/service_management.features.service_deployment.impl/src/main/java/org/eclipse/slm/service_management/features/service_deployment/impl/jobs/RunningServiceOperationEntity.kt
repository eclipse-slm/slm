package org.eclipse.slm.service_management.features.service_deployment.impl.jobs

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * An update or rollback whose ansible job was submitted and whose result is still awaited. It lets the service
 * management pick the operation up again after a restart (see [RunningOperationRecovery]); the row is removed when
 * the operation is completed or dropped as stale.
 */
@Entity
@Table(name = "service_running_operation")
class RunningServiceOperationEntity() {
    /** Key of the [ServiceJobRegistry]: `<correlationType>:<serviceInstanceId>`. */
    @field:Id
    @field:Column(name = "operation_key", length = 80)
    lateinit var key: String

    @field:Column(name = "service_instance_id", nullable = false)
    lateinit var serviceInstanceId: UUID

    @field:Column(name = "ansible_job_id")
    var ansibleJobId: UUID? = null

    @field:Column(name = "submitted_at")
    var submittedAt: Instant? = null

    /** JSON of [RunningOperationSnapshot]. */
    @field:Column(name = "payload", columnDefinition = "LONGTEXT", nullable = false)
    lateinit var payload: String
}
