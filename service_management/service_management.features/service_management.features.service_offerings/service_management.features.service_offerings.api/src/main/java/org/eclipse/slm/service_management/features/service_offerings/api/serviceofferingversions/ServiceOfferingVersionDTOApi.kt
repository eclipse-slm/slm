package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRequirement
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.format.annotation.DateTimeFormat
import java.util.*

@JsonInclude(JsonInclude.Include.NON_NULL)
open class ServiceOfferingVersionDTOApi {

    private val LOG: Logger = LoggerFactory.getLogger(ServiceOfferingVersionDTOApi::class.java)

    @JsonProperty("id", required = false)
    var id: UUID? = null

    @JsonProperty("serviceOfferingId", required = true)
    var serviceOfferingId: UUID? = null

    @JsonProperty("version", required = true)
    var version: String? = null

    @JsonProperty("created", required = false, access = JsonProperty.Access.READ_ONLY)
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    var created: Date? = Calendar.getInstance().time

    @JsonProperty("serviceOptionCategories", required = false)
    var serviceOptionCategories: List<ServiceOptionCategory> = mutableListOf()

    @JsonProperty("serviceRequirements", required = false)
    var serviceRequirements: List<ServiceRequirement> = mutableListOf()

    @JsonProperty("serviceRepositories", required = false)
    var serviceRepositories: List<UUID> = mutableListOf()

    @JsonProperty("deploymentDefinition", required = true)
    open var deploymentDefinition: DeploymentDefinition? = null

    @JsonProperty("servicePorts", required = false)
    var servicePorts: List<Int> = mutableListOf()

    @JsonProperty("postDeploymentCheck", required = false)
    var postDeploymentCheck: PostDeploymentCheckRule? = null

    @JsonProperty("contentHash", required = false, access = JsonProperty.Access.READ_ONLY)
    var contentHash: String? = null
    /**
     * Dependencies on other service offerings. Null (not sent) on update keeps the stored ones, an empty list removes
     * them, so clients that do not know the field do not wipe them.
     */
    @JsonProperty("dependencies", required = false)
    var dependencies: List<ServiceOfferingVersionDependency>? = null

    /**
     * Bill of materials (CycloneDX JSON document as string), only accepted on create and update. Not returned, it is
     * read with GET .../bill-of-materials. Null on update keeps the stored one (removed with DELETE .../bill-of-materials).
     */
    @JsonProperty("billOfMaterials", required = false, access = JsonProperty.Access.WRITE_ONLY)
    var billOfMaterials: String? = null

    /** Whether the version has a bill of materials, set by the service when it returns versions (read-only) */
    @JsonProperty("hasBillOfMaterials", required = false, access = JsonProperty.Access.READ_ONLY)
    var hasBillOfMaterials: Boolean? = null
}
