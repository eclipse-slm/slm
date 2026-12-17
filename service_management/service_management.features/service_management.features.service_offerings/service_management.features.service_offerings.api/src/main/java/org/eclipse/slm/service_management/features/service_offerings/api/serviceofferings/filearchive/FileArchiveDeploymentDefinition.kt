package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.filearchive

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonTypeName
import org.eclipse.slm.common.model.DeploymentType
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.DeploymentDefinition
import org.eclipse.slm.service_management.features.service_offerings.api.serviceofferings.FileArtifactDeploymentDefinition

/** Delivers a file archive (tar.gz or zip) to the target; unpacking and activation are done by the capability. */
@JsonTypeName("FILE_ARCHIVE")
class FileArchiveDeploymentDefinition : DeploymentDefinition(DeploymentType.FILE_ARCHIVE), FileArtifactDeploymentDefinition {
    @JsonProperty("archivePath")
    var archivePath = ""

    /** "tar.gz" or "zip" */
    @JsonProperty("archiveType")
    var archiveType = ""

    @JsonProperty("archiveFilename")
    var archiveFilename = ""

    /**
     * Free, offering-specific playbook variables, passed unchanged as top-level playbook variables (the core does not
     * interpret the keys). String values may reference service option values of the order as `${<option key>}`.
     */
    @JsonProperty("variables")
    var variables: Map<String, Any?> = mutableMapOf()

    /** Like [variables], but passed as secret variables (`slm_secrets.params.<key>`). Prefer `${<option key>}` references over fixed secrets. */
    @JsonProperty("secretVariables")
    var secretVariables: Map<String, String> = mutableMapOf()

    @JsonProperty("sha256")
    override var sha256 = ""

    @get:JsonIgnore
    override var filePath: String
        get() = archivePath
        set(value) { archivePath = value }

    @get:JsonIgnore
    override var fileName: String
        get() = archiveFilename
        set(value) { archiveFilename = value }
}
