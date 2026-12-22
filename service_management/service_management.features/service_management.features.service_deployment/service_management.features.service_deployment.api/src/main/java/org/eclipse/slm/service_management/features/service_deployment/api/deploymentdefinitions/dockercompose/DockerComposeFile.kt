package org.eclipse.slm.service_management.features.service_deployment.api.deploymentdefinitions.dockercompose

import com.fasterxml.jackson.annotation.JsonValue
import tools.jackson.databind.json.JsonMapper

/**
 * Compose file as passed to the deployment. Service Management only changes the parts that have a property here (see
 * also [DockerComposeFileService]); everything else is in [additional] and passed on as it is in the file.
 */
class DockerComposeFile(
    var services: Map<String, DockerComposeFileService>,
    var volumes: Map<String, Any?>? = null,
    val additional: Map<String, Any?> = emptyMap()
) {
    @JsonValue
    fun toMap(): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        result["services"] = services.mapValues { it.value.toMap() }
        volumes?.takeIf { it.isNotEmpty() }?.let { volumes ->
            result["volumes"] = volumes.mapValues { it.value ?: mapOf("driver" to "local") }
        }
        result.putAll(additional)
        return result
    }

    fun toJsonString(): String = JsonMapper.builder().build().writeValueAsString(toMap())
}
