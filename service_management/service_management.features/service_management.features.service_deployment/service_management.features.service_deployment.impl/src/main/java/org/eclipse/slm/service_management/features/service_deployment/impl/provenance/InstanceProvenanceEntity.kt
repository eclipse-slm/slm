package org.eclipse.slm.service_management.features.service_deployment.impl.provenance

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant
import java.util.UUID

/**
 * What the provenance of an instance needs after the live instance is gone (undeploy) or never existed (failed first
 * deployment): the device, the installed version, the state and a snapshot of the owner groups for read access.
 */
@Entity
@Table(name = "service_instance_provenance")
class InstanceProvenanceEntity() {
    @field:Id
    @field:Column(name = "service_instance_id")
    lateinit var serviceInstanceId: UUID

    @field:Column(name = "resource_id")
    var resourceId: UUID? = null

    @field:Column(name = "service_offering_version_id")
    var serviceOfferingVersionId: UUID? = null

    /** DEPLOYED, UNDEPLOYED or FAILED (first deployment failed, the instance never existed). */
    @field:Column(name = "state", nullable = false)
    var state: String = "DEPLOYED"

    @field:Column(name = "state_changed_at", nullable = false)
    var stateChangedAt: Instant = Instant.now()

    @field:Column(name = "owner_groups", columnDefinition = "LONGTEXT")
    @field:JdbcTypeCode(SqlTypes.JSON)
    var ownerGroups: MutableList<String> = mutableListOf()
}
