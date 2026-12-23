package org.eclipse.slm.resource_management.features.production_windows.jobs

import com.fasterxml.jackson.annotation.JsonIgnore
import jakarta.persistence.*
import org.eclipse.slm.common.model.AbstractBaseEntityUuid
import org.eclipse.slm.resource_management.common.jobguard.ResourceJobKind
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.util.*

/**
 * A job of the resource management (capability, cluster, firmware) that waits, or waited, for the production windows of
 * the resources it changes.
 */
@Entity
@Table(name = "gated_resource_job", indexes = [Index(name = "idx_gated_resource_job_state", columnList = "state")])
class GatedResourceJob(id: UUID? = null) : AbstractBaseEntityUuid(id) {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var kind: ResourceJobKind = ResourceJobKind.CAPABILITY_INSTALL

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var state: GatedResourceJobState = GatedResourceJobState.WAITING

    /** All resources the job changes, for a cluster the cluster itself and its members. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT", nullable = false)
    var resourceIds: List<UUID> = listOf()

    /** The approved change request the job runs for, null for a job without change control. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 36)
    var changeRequestId: UUID? = null

    /** What the job changes, for the approvers. */
    var subject: String? = null

    var subjectId: String? = null

    var fromVersion: String? = null

    var toVersion: String? = null

    /** Salted hash over the job with its payload, only for jobs that need an approval. */
    @get:JsonIgnore
    @set:JsonIgnore
    @Column(length = 64)
    var contentHash: String? = null

    /** Of the started job, for its handler. */
    @get:JsonIgnore
    @set:JsonIgnore
    var reference: String? = null

    /** The windows (resource id to profile id) that all have to be open at the same time. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT", nullable = false)
    var windows: Map<UUID, UUID> = mapOf()

    /**
     * Parameters of the job for its handler, only set while the job is stored or started. Never in the database or
     * returned by the API: they can contain passwords, see [payloadRef].
     */
    @get:JsonIgnore
    @set:JsonIgnore
    @Transient
    var payload: String? = null

    /** Where [GatedResourceJobPayloads] keeps the payload, null as soon as it is deleted. */
    @get:JsonIgnore
    @set:JsonIgnore
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 36)
    var payloadRef: UUID? = null

    /** Keycloak subject of the user whose rights were checked when the job was requested. */
    @Column(nullable = false)
    var requestedBy: String = ""

    /** The resources (and the cluster) the requester could change when they requested the job; checked again at the start. */
    @get:JsonIgnore
    @set:JsonIgnore
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT", nullable = false)
    var accessChecked: List<UUID> = listOf()

    var created: Date = Date()

    /** The job does not start after this time (TIMED_OUT). */
    var deadline: Date = Date()

    var pollIntervalSeconds: Int = 60

    var lastEvaluatedAt: Date? = null

    /** Why a window was closed at the last evaluation. */
    @Column(length = 2000)
    var lastEvaluation: String? = null

    /** When the closed windows open next according to their calendars, if known for all of them. */
    var nextWindowStart: Date? = null

    /** STARTED, TIMED_OUT, CANCELLED or FAILED since. */
    var finishedAt: Date? = null

    var cancelledBy: String? = null

    /** Why the job did not start (FAILED, TIMED_OUT). */
    @Column(length = 2000)
    var failure: String? = null
}

enum class GatedResourceJobState {
    /** The resource is under change control: the job waits for the approval of a change request. */
    AWAITING_APPROVAL,
    WAITING,
    /** The windows opened and the job is being submitted; after a restart it becomes FAILED and is not started again. */
    STARTING,
    STARTED,
    TIMED_OUT,
    CANCELLED,
    FAILED
}
