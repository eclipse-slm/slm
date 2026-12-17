package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinitionDTOFileImport
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRequirement
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.*

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
open class ServiceOfferingVersionDTOFileImport {

    private val LOG: Logger = LoggerFactory.getLogger(ServiceOfferingVersionDTOFileImport::class.java)

    @JsonProperty("id", required = false)
    var id: UUID? = null

    @JsonProperty("version", required = true)
    var version: String? = null

    @JsonProperty("serviceOptionCategories", required = false)
    var serviceOptionCategories: List<ServiceOptionCategory> = mutableListOf()

    @JsonProperty("serviceRequirements", required = false)
    var serviceRequirements: List<ServiceRequirement> = mutableListOf()

    @JsonProperty("serviceRepositories", required = false)
    var serviceRepositories: List<UUID> = mutableListOf()

    @JsonProperty("deploymentDefinition", required = true)
    open var deploymentDefinition: DeploymentDefinitionDTOFileImport? = null

    @JsonProperty("servicePorts", required = false)
    var servicePorts: List<Int> = mutableListOf()

    @JsonProperty("postDeploymentCheck", required = false)
    var postDeploymentCheck: PostDeploymentCheckRule? = null

    @JsonProperty("dependencies", required = false)
    var dependencies: List<ServiceOfferingVersionDependency> = mutableListOf()

    /**
     * Name of a file next to the service offering definition with the bill of materials of the version (CycloneDX
     * JSON), optional
     */
    @JsonProperty("bomFilename", required = false)
    var bomFilename: String? = null
}
