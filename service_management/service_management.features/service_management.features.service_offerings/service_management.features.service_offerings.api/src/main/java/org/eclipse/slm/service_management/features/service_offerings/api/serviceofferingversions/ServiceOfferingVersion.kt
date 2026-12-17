package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.persistence.*
import org.eclipse.slm.common.model.DeploymentType
import org.eclipse.slm.common.model.AbstractBaseEntityUuid
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceOffering
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.ServiceRequirement
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOption
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionCategory
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionType
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.options.ServiceOptionValue
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions.dependencies.ServiceOfferingVersionDependency
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.*
import kotlin.jvm.Transient

@Entity
@Table(name = "service_offering_version", uniqueConstraints = [
    UniqueConstraint(
        name = "UniqueVersionNamePerServiceOffering",
        columnNames = ["version", "service_offering_id"]
    )])
@DiscriminatorColumn(name = "deployment_type", discriminatorType = DiscriminatorType.STRING)

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
class ServiceOfferingVersion(
    id: UUID? = null,
    serviceOffering: ServiceOffering?,
    version: String,
    deploymentDefinition: DeploymentDefinition?
)
    : AbstractBaseEntityUuid(id) {
    constructor() : this(null, null, "", null) {
    }

    @Transient
    private val LOG: Logger = LoggerFactory.getLogger(ServiceOfferingVersion::class.java)

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name="service_offering_id", nullable = false)
    var serviceOffering: ServiceOffering? = serviceOffering

    @Column(name = "version", nullable = false)
    var version = version

    @Column(name = "created", nullable = false)
    var created: Date = Calendar.getInstance().time

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "service_option_categories", columnDefinition = "LONGTEXT")
    var serviceOptionCategories: List<ServiceOptionCategory> = mutableListOf()

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "service_requirements", columnDefinition = "LONGTEXT")
    var serviceRequirements: List<ServiceRequirement> = mutableListOf()

    @JdbcTypeCode(SqlTypes.JSON)
    @JsonProperty("serviceRepositories")
    @Column(name = "service_repositories", columnDefinition = "LONGTEXT")
    var serviceRepositories: List<UUID> = mutableListOf()

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "deployment_definition", columnDefinition = "LONGTEXT", nullable = false)
    var deploymentDefinition: DeploymentDefinition? = deploymentDefinition

    @JdbcTypeCode(SqlTypes.JSON)
    @JsonProperty("servicePorts")
    @Column(name = "service_ports", columnDefinition = "LONGTEXT")
    var servicePorts: List<Int> = mutableListOf()

    /** Check run after an update to this version, with automatic rollback if it fails (null: no check). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "post_deployment_check", columnDefinition = "LONGTEXT")
    var postDeploymentCheck: PostDeploymentCheckRule? = null

    /** Hash of everything that changes what is installed, see [ServiceOfferingVersionContentHash]. Calculated, read-only. */
    @get:jakarta.persistence.Transient
    @get:JsonProperty("contentHash", access = JsonProperty.Access.READ_ONLY)
    val contentHash: String
        get() = ServiceOfferingVersionContentHash.of(this)

    /**
     * Service instances of other service offerings that have to run when an instance of this version is deployed.
     * The bill of materials is no field of the version, see [ServiceOfferingVersionBillOfMaterials].
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @JsonProperty("dependencies")
    @Column(name = "dependencies", columnDefinition = "LONGTEXT")
    var dependencies: List<ServiceOfferingVersionDependency> = mutableListOf()

    @Throws(ServiceOptionNotFoundException::class)
    fun getServiceOptionOfValue(serviceOptionValue: ServiceOptionValue): ServiceOption
    {
        for (serviceOptionCategory in serviceOptionCategories)
        {
            for (serviceOption in serviceOptionCategory.serviceOptions)
            {
                if (serviceOption.id == serviceOptionValue.serviceOptionId)
                {
                    return serviceOption
                }
            }
        }

        throw ServiceOptionNotFoundException(serviceOptionValue, this)
    }

    fun filterServiceOptionValuesByOptionType(
        serviceOptionValues: Collection<ServiceOptionValue>,
        serviceOptionType: ServiceOptionType
    )
    : List<ServiceOptionValue> {

        var filteredServiceOptions = serviceOptionValues.filter { serviceOptionValue ->
            var serviceOption = this.getServiceOptionOfValue(serviceOptionValue)
            return@filter serviceOption.optionType == serviceOptionType
        }

        return filteredServiceOptions
    }

    @JsonIgnore
    @Column(name = "deployment_type", nullable = false)
    fun getDeploymentType(): DeploymentType? {
        return this.deploymentDefinition?.deploymentType
    }

    override fun toString(): String {
        return "[id=${this.id} version='${this.version}']"
    }
}
