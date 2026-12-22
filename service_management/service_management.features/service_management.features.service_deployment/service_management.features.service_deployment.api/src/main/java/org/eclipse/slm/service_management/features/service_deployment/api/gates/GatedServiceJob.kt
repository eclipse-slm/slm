package org.eclipse.slm.service_management.features.service_deployment.api.gates

import com.fasterxml.jackson.annotation.JsonIgnore
import jakarta.persistence.*
import org.eclipse.slm.common.model.AbstractBaseEntityUuid
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.util.*

/**
 * A service job that waits for the production window of its resource. Only the intent is stored (what, on which
 * instance or capability service, for whom); the job itself (variables, secrets, download URLs) is built when the
 * window opens, as system (role slm-system) on behalf of [requestedBy], whose rights are checked when the job is
 * requested and again before it starts. Survives a restart of the service management.
 */
@Entity
@Table(name = "gated_service_job", indexes = [
    Index(name = "idx_gated_service_job_state", columnList = "state"),
    Index(name = "idx_gated_service_job_instance", columnList = "serviceInstanceId")
])
class GatedServiceJob(id: UUID? = null) : AbstractBaseEntityUuid(id) {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var type: GatedJobType = GatedJobType.UPDATE

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var state: GatedJobState = GatedJobState.WAITING

    /** Resource (device or cluster) whose production window gates the job. */
    @Column(length = 36, nullable = false)
    var resourceId: UUID? = null

    /** Instance to update, roll back or undeploy; for a deployment the id the new instance will get. */
    @Column(length = 36)
    var serviceInstanceId: UUID? = null

    @Column(length = 36)
    var serviceOfferingId: UUID? = null

    /** Target version (deploy, update, rollback). */
    @Column(length = 36)
    var serviceOfferingVersionId: UUID? = null

    /** Deployment only: capability service to deploy to. */
    @Column(length = 36)
    var deploymentCapabilityServiceId: UUID? = null

    /**
     * Deployment: the resolved service option values of the order; update: the values to change. Never returned by the API (they can contain
     * passwords); only used to build the job when the window opens.
     */
    @get:JsonIgnore
    @set:JsonIgnore
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT")
    var serviceOptionValues: List<ServiceOptionValue>? = null

    @Column(length = 1000)
    var reason: String? = null

    /** Deployment only: owners of the instance from the order (e.g. of an approved change request), else null. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT")
    var owners: List<String>? = null

    /** Deployment only: subjects that may operate the instance (see ServiceOrder.operators), else null. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT")
    var operators: List<String>? = null

    /** Keycloak subject of the user whose rights were checked when the job was requested. */
    @Column(nullable = false)
    var requestedBy: String = ""

    var changeRequestId: UUID? = null

    /** Service order the job started (set with STARTED; none for UNDEPLOY, which has no order). */
    var serviceOrderId: UUID? = null

    @Column(length = 36, nullable = false)
    var profileId: UUID? = null

    /** How often the window is looked at, as the resource management told at the last evaluation. */
    var pollIntervalSeconds: Int = 60

    var created: Date = Date()

    /** The job does not start after this time (TIMED_OUT). */
    var deadline: Date = Date()

    var lastEvaluatedAt: Date? = null

    /** Why the window was closed at the last evaluation. */
    @Column(length = 2000)
    var lastEvaluation: String? = null

    /** Start of the next window according to the calendar, if known. */
    var nextWindowStart: Date? = null

    /** STARTED, TIMED_OUT, CANCELLED or FAILED since. */
    var finishedAt: Date? = null

    /** Who cancelled the job, or which job replaced it. */
    var cancelledBy: String? = null

    /** Why the start failed (state FAILED). */
    @Column(length = 2000)
    var failure: String? = null
}

enum class GatedJobType {
    DEPLOY,
    UPDATE,
    ROLLBACK,
    UNDEPLOY
}

enum class GatedJobState {
    /** Waits for the production window. */
    WAITING,
    /**
     * The window opened and the job is being submitted. Set atomically (version of the entity) before the start, so a
     * concurrent cancel fails instead of being overwritten; left over after a restart, it becomes FAILED and is not
     * started again.
     */
    STARTING,
    /** The window opened and the service job was submitted (its result is in the order / history of the instance). */
    STARTED,
    /** The window did not open before the deadline; the job did not start. */
    TIMED_OUT,
    /** Cancelled by a user, or replaced by a rollback or undeployment of the same instance. */
    CANCELLED,
    /** Submitting the job failed or was refused, or the start was interrupted by a restart. */
    FAILED
}
