package org.eclipse.slm.service_management.features.service_deployment.api.deployment

import org.eclipse.slm.service_management.features.service_deployment.api.serviceinstances.ServiceInstance
import java.time.Instant
import java.util.UUID

data class DeploymentJobRun(

    override val userUuid: String,

    val serviceInstance: ServiceInstance,

    val serviceOrder: ServiceOrder

) : ServiceJobRun {

    override val correlationType: String
        get() = ServiceJobRun.CORRELATION_TYPE_DEPLOY

    override val serviceInstanceId: UUID = serviceInstance.id

    @Volatile
    override var submittedAt: Instant? = null

    @Volatile
    override var timeoutMinutes: Int? = null

    @Volatile
    override var ansibleJobId: UUID? = null
}
