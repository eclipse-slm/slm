package org.eclipse.slm.service_management.features.service_deployment.api.checks

import org.eclipse.slm.service_management.features.service_deployment.api.deployment.ServiceJobRun
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** One running CHECK job of a service instance; [result] completes when the job finished. */
class CheckJobRun(
    override val userUuid: String,
    override val serviceInstanceId: UUID,
    val result: CompletableFuture<CheckResult> = CompletableFuture()
) : ServiceJobRun {

    override val correlationType: String
        get() = ServiceJobRun.CORRELATION_TYPE_CHECK

    @Volatile
    override var submittedAt: Instant? = null

    @Volatile
    override var timeoutMinutes: Int? = null

    @Volatile
    override var ansibleJobId: UUID? = null

    /** User whose update is verified: may read the log of the check job (see [ServiceJobRun.onBehalfOf]). */
    @Volatile
    override var onBehalfOf: String? = null
}
