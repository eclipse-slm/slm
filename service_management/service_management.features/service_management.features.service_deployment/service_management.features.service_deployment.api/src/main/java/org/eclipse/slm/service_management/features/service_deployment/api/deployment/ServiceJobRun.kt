package org.eclipse.slm.service_management.features.service_deployment.api.deployment

import java.time.Instant
import java.util.UUID

/**
 * A running service operation (deploy / update / undeploy) whose ansible job result is awaited. Kept in memory under
 * [key] (`<correlationType>:<serviceInstanceId>`) until the first final job event of its ansible job or the stale
 * entry cleanup removes it.
 *
 * Holds instead of the user's JWT only the user UUID (the JWT subject), the only part of the token used to complete
 * the operation.
 */
interface ServiceJobRun {

    /** One of [CORRELATION_TYPE_DEPLOY], [CORRELATION_TYPE_UPDATE], [CORRELATION_TYPE_UNDEPLOY], [CORRELATION_TYPE_CHECK]. */
    val correlationType: String

    /** Id of the service instance, also the correlation id of the job. */
    val serviceInstanceId: UUID

    /** Subject of the JWT of the user who started the operation (user UUID in Keycloak). */
    val userUuid: String

    /** Time the job was registered, right before it was submitted. */
    var submittedAt: Instant?

    /**
     * Timeout (minutes) actually sent with the job: the action's own timeout or the configured default. Base of the
     * stale entry cutoff.
     */
    var timeoutMinutes: Int?

    /** Id of the ansible job returned by the submission; `null` before and if the outcome of the submission is unknown. */
    var ansibleJobId: UUID?

    /**
     * Subject of the user the operation runs for when it runs as the service account (automatic rollback, check),
     * `null` if the job belongs to the user who started it. This user may read the log of the job.
     */
    val onBehalfOf: String?
        get() = null

    val key: String
        get() = key(correlationType, serviceInstanceId.toString())

    companion object {
        const val CORRELATION_TYPE_DEPLOY = "SERVICE_DEPLOY"
        const val CORRELATION_TYPE_UPDATE = "SERVICE_UPDATE"
        const val CORRELATION_TYPE_UNDEPLOY = "SERVICE_UNDEPLOY"
        const val CORRELATION_TYPE_CHECK = "SERVICE_CHECK"

        @JvmStatic
        fun key(correlationType: String, serviceInstanceId: String): String = "$correlationType:$serviceInstanceId"
    }
}
