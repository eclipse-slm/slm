package org.eclipse.slm.service_management.features.service_deployment.api.provenance

import java.security.Principal
import java.util.UUID

/**
 * Access to the provenance of a service instance, independent of the live instance: it works after the undeployment
 * and for instances whose first deployment failed, based on a snapshot of the owner groups.
 */
interface InstanceProvenanceAccess {
    /** True if the instance is known to the provenance (also when undeployed). */
    fun exists(serviceInstanceId: UUID): Boolean

    /** Admins and members of an owner group of the instance; false without an authenticated user. */
    fun canAccess(serviceInstanceId: UUID, principal: Principal?): Boolean
}
