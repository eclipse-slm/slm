package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import java.io.Serializable
import java.util.UUID

/**
 * Dependency of a service offering version on a service instance of another service offering: when an instance of the
 * version is deployed or updated, an instance of [serviceOfferingId] in a version matching [versionRange] has to run
 * (on the same resource for [ServiceOfferingVersionDependencyScope.SAME_RESOURCE]).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
class ServiceOfferingVersionDependency() : Serializable {

    @JsonProperty("serviceOfferingId", required = true)
    var serviceOfferingId: UUID? = null

    /** Version range, see [VersionRange], e.g. `>=1.2.0 <2.0.0`. Empty or `*` matches every version. */
    @JsonProperty("versionRange", required = false)
    var versionRange: String = ""

    @JsonProperty("scope", required = false)
    var scope: ServiceOfferingVersionDependencyScope = ServiceOfferingVersionDependencyScope.ANY

    constructor(serviceOfferingId: UUID?, versionRange: String, scope: ServiceOfferingVersionDependencyScope) : this() {
        this.serviceOfferingId = serviceOfferingId
        this.versionRange = versionRange
        this.scope = scope
    }

    override fun toString(): String {
        return "[serviceOfferingId=$serviceOfferingId versionRange='$versionRange' scope=$scope]"
    }
}
