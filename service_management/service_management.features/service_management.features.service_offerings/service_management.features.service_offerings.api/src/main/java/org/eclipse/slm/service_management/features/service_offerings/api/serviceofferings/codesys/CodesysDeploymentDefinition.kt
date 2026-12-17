package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.codesys

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonTypeName
import org.eclipse.slm.common.model.DeploymentType
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.FileArtifactDeploymentDefinition

@JsonTypeName("CODESYS")
class CodesysDeploymentDefinition : DeploymentDefinition(DeploymentType.CODESYS), FileArtifactDeploymentDefinition {
    @JsonProperty("applicationPath")
    var applicationPath = ""

    @JsonProperty("sha256")
    override var sha256 = ""

    @get:JsonIgnore
    override var filePath: String
        get() = applicationPath
        set(value) { applicationPath = value }

    @get:JsonIgnore
    override var fileName: String
        get() = "application.zip"
        set(_) {}
}
