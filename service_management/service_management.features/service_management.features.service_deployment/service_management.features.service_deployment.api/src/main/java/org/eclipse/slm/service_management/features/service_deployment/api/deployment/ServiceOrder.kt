package org.eclipse.slm.service_management.features.service_deployment.api.deployment

import jakarta.persistence.*
import org.eclipse.slm.common.model.AbstractBaseEntityUuid
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.util.*

@Entity
@Table(name = "service_order")
class ServiceOrder(id: UUID? = null) : AbstractBaseEntityUuid(id) {

    var created: Date = Calendar.getInstance().time

    @Column(length = 36, nullable = false)
    var serviceInstanceId: UUID? = null

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT")
    var serviceOptionValues: List<ServiceOptionValue> = ArrayList()

    @Column(length = 36, nullable = false)
    var deploymentCapabilityServiceId: UUID? = null

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var serviceOrderResult: ServiceOrderResult? = null

    /** Version of the service offering this order brought the instance to (null for orders created before the history existed). */
    @Column(length = 36)
    var serviceOfferingVersionId: UUID? = null

    /**
     * Content hash of the offering version ([ServiceOfferingVersion.contentHash]) when the order was submitted, i.e.
     * what was installed. A rollback without approval is only allowed to a version whose current content still has
     * this hash. Null for orders created before: then the rollback is refused (fail closed).
     */
    @Column(length = 64)
    var contentHash: String? = null

    @Enumerated(EnumType.STRING)
    var type: ServiceOrderType? = null

    /** User (Keycloak id) or system actor that triggered the order. */
    var triggeredBy: String? = null

    /** Why the order was triggered (e.g. the reason of an automatic rollback). */
    @Column(length = 1000)
    var reason: String? = null

    /**
     * Keycloak subject of the user whose rights were checked when the order was decided (submitter, or approver when
     * a change request executes). Set if the order runs as system without that user's token.
     */
    var onBehalfOf: String? = null

    /**
     * OAuth client (authorized party of the token) through which the order was requested, e.g. the UI or an agent
     * gateway acting with the user's token.
     */
    var requestedVia: String? = null

    /**
     * Owners of the new service instance (access policy subjects, e.g. "/users/<subject>" or owner groups of the
     * target resource), if not the token's user (e.g. a change request that runs as system). Ownership only; rights
     * and audit use [onBehalfOf].
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT")
    var owners: List<String>? = null

    /**
     * Owner group the client asks for when it orders (full path, "/userGroups/<name>"); the order endpoint checks that
     * the caller is a member and turns it into [owners]. Without it the instance belongs to the user. Not stored.
     */
    @jakarta.persistence.Transient
    var ownerGroup: String? = null

    /**
     * Subjects that may operate the new service instance (read it, start jobs and propose changes) without owning it,
     * e.g. the agent that asked for it by a change request ("/users/<subject>").
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "LONGTEXT")
    var operators: List<String>? = null

    /** Change request that authorised this order, if any. */
    var changeRequestId: java.util.UUID? = null

    @Column(length = 36)
    var ansibleJobId: UUID? = null

    /** State of the post-deployment verification of this order (null: no check configured). */
    @Enumerated(EnumType.STRING)
    var verificationState: VerificationState? = null

    /** End of the observation window while [verificationState] is PENDING. */
    var verificationDeadline: Date? = null

    /** Time of the last started check while PENDING. */
    var lastCheckAt: Date? = null

    /** Result of the last finished check while PENDING (PASSED, ERROR), so a window cannot end verified after an ERROR. */
    @Column(length = 20)
    var verificationLastResult: String? = null

    /** Number of checks that passed during the observation window. */
    var verificationPassedChecks: Int = 0

}
