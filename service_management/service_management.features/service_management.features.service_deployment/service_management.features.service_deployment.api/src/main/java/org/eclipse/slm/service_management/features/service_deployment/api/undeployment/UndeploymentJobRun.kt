package org.eclipse.slm.service_management.features.service_deployment.api.undeployment

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun
import java.time.Instant
import java.util.UUID

data class UndeploymentJobRun(

    override val userUuid: String,

    override val serviceInstanceId: UUID,

    val resourceId: UUID

) : ServiceJobRun {

    override val correlationType: String
        get() = ServiceJobRun.CORRELATION_TYPE_UNDEPLOY

    @Volatile
    override var submittedAt: Instant? = null

    @Volatile
    override var timeoutMinutes: Int? = null

    @Volatile
    override var ansibleJobId: UUID? = null

    /** Person whose rights were checked when the undeployment was decided, if it runs as system (see ServiceOrder). */
    @Volatile
    override var onBehalfOf: String? = null

    /** Change request that authorised the undeployment, if any. */
    @Volatile
    var changeRequestId: UUID? = null

    /** OAuth client through which the undeployment was requested (see ServiceOrder.requestedVia). */
    @Volatile
    var requestedVia: String? = null
}
