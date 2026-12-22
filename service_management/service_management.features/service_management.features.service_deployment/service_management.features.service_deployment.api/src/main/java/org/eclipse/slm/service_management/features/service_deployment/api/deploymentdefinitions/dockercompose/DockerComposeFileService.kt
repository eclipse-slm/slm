package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose

import com.fasterxml.jackson.annotation.JsonValue

/**
 * Service of a compose file. [ports] and [volumes] hold the entries as written in the file, i.e. a string (short
 * syntax) or a map (long syntax). Fields Service Management does not change (e.g. command, user, read_only, configs) are
 * in [additional].
 */
class DockerComposeFileService(
    var image: String? = null,
    var ports: List<Any> = ArrayList(),
    var environment: DockerComposeFileEnvironment = DockerComposeFileEnvironment(),
    var volumes: List<Any> = ArrayList(),
    var labels: DockerComposeFileLabels = DockerComposeFileLabels(),
    var envFiles: List<DockerComposeFileEnvFile> = ArrayList(),
    val additional: Map<String, Any?> = emptyMap()
) {
    /** Without [envFiles]: the files do not exist on the target, their variables are merged into [environment]. */
    @JsonValue
    fun toMap(): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        image?.let { result["image"] = it }
        if (ports.isNotEmpty()) result["ports"] = ports
        if (environment.isNotEmpty()) result["environment"] = environment
        if (volumes.isNotEmpty()) result["volumes"] = volumes
        if (labels.isNotEmpty()) result["labels"] = labels
        result.putAll(additional)
        return result
    }
}
