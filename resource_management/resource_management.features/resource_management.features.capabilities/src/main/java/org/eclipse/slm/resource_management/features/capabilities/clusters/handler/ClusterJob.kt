package org.eclipse.slm.resource_management.features.capabilities.clusters.handler

import org.eclipse.slm.resource_management.features.capabilities.clusters.MultiHostCapabilityService
import org.eclipse.slm.resource_management.features.capabilities.clusters.ScaleOperation
import org.eclipse.slm.resource_management.features.capabilities.clusters.model.ClusterCreateRequest
import java.time.Instant
import java.util.UUID

/**
 * A running cluster operation (create / scale / delete) whose ansible job result is awaited. Kept in memory by
 * [ClusterJobRegistry] under [key] (`<correlationType>:<clusterServiceId>`) until the first final job event or the
 * stale entry cleanup removes it.
 *
 * Holds instead of the user's JWT only the user UUID (JWT subject), the recipient of the notification.
 */
class ClusterJob(
    /** One of [CORRELATION_TYPE_CREATE], [CORRELATION_TYPE_SCALE], [CORRELATION_TYPE_DELETE]. */
    val correlationType: String,
    val multiHostCapabilityService: MultiHostCapabilityService,
    /** Subject of the JWT of the user who started the operation. */
    val userUuid: String?
) {
    var scaleOperation: ScaleOperation? = null

    var clusterCreateRequest: ClusterCreateRequest? = null

    /** Time the job was registered, right before it was submitted. */
    @Volatile
    var submittedAt: Instant? = null

    /**
     * Timeout (minutes) actually sent with the job: the action's own timeout or the configured default. Base of the
     * stale entry cutoff.
     */
    @Volatile
    var timeoutMinutes: Int? = null

    /** Id of the ansible job returned by the submission; `null` before and if the outcome of the submission is unknown. */
    @Volatile
    var ansibleJobId: UUID? = null

    /** Id of the cluster (the capability service's DB id), also the correlation id of the job. */
    val clusterServiceId: String
        get() = multiHostCapabilityService.serviceId.toString()

    val key: String
        get() = key(correlationType, clusterServiceId)

    companion object {
        const val CORRELATION_TYPE_CREATE = "CLUSTER_CREATE"
        const val CORRELATION_TYPE_SCALE = "CLUSTER_SCALE"
        const val CORRELATION_TYPE_DELETE = "CLUSTER_DELETE"

        @JvmStatic
        fun key(correlationType: String, clusterServiceId: String): String = "$correlationType:$clusterServiceId"
    }
}
