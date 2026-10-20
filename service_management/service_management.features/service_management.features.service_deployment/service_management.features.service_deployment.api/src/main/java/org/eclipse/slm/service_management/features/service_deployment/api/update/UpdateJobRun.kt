package org.eclipse.slm.service_management.features.service_deployment.api.update

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.ServiceOfferingVersion
import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceOrder
import java.time.Instant
import java.util.UUID

data class UpdateJobRun(

    override val userUuid: String,

    override val serviceInstanceId: UUID,

    val serviceOrder: ServiceOrder,

    val resourceId: UUID,

    val serviceOfferingVersion: ServiceOfferingVersion,

) : ServiceJobRun {

    override val correlationType: String
        get() = ServiceJobRun.CORRELATION_TYPE_UPDATE

    @Volatile
    override var submittedAt: Instant? = null

    @Volatile
    override var timeoutMinutes: Int? = null

    @Volatile
    override var ansibleJobId: UUID? = null
}
